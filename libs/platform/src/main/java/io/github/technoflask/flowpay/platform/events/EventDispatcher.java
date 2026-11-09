package io.github.technoflask.flowpay.platform.events;

import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.support.KafkaUtils;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Routes records from a {@code @KafkaListener} to their handlers by {@code ce_type} and {@code
 * ce_eventversion}, once per consumer group (ADR-0002, ADR-0011). Built with {@link
 * EventDispatchers#builder()}:
 *
 * {@snippet :
 * EventDispatcher dispatcher = dispatchers.builder()
 *         .on("flowpay.kyc.KycVerified", 1, KycVerified.class, provisionWallet::handle)
 *         .build();
 *
 * @KafkaListener(topics = "flowpay.kyc.application", groupId = "wallet-service.provision-wallet")
 * void onEvent(ConsumerRecord<String, String> record) {
 *     dispatcher.dispatch(record);
 * }
 * }
 *
 * <p>For each record:
 *
 * <ol>
 *   <li>A type with no handler is skipped: a topic carries every event of its aggregate (ADR-0011).
 *   <li>Missing or malformed CloudEvents headers, an unknown version of a handled type, and a
 *       payload that does not deserialize or validate throw {@link NonRetryableEventException}: the
 *       record goes to the DLT at once.
 *   <li>Otherwise, a {@link PreparedEventHandler} (registered with {@link Builder#onPrepared})
 *       prepares, outside any transaction. A duplicate is prepared too.
 *   <li>Then, in one transaction, the event is recorded in the {@link Inbox} under the listener's
 *       consumer group and the handler runs. A duplicate is skipped.
 * </ol>
 */
public final class EventDispatcher {

    private static final Logger log = LoggerFactory.getLogger(EventDispatcher.class);

    private final Map<String, Map<Integer, Route<?>>> routes;
    private final Inbox inbox;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final TransactionTemplate transaction;
    private final ConstraintRegistry constraints;

    private EventDispatcher(Map<String, Map<Integer, Route<?>>> routes, Builder builder) {
        this.routes = routes;
        this.inbox = builder.inbox;
        this.jsonMapper = builder.jsonMapper;
        this.validator = builder.validator;
        this.transaction = builder.transaction;
        this.constraints = builder.constraints;
    }

    /**
     * Handles one record. Call it from a {@code @KafkaListener} method, whose thread carries the
     * consumer group.
     *
     * @throws NonRetryableEventException if the record can never be processed
     */
    public void dispatch(ConsumerRecord<String, String> record) {
        String type = requiredHeader(record, "ce_type");
        Map<Integer, Route<?>> versions = routes.get(type);
        if (versions == null) {
            log.debug("Skipping {}: no handler for the type", type);
            return;
        }
        int version = parse(record, "ce_eventversion", Integer::parseInt);
        Route<?> route = versions.get(version);
        if (route == null) {
            throw new NonRetryableEventException(
                    "Unknown version %d of %s; handled: %s"
                            .formatted(version, type, versions.keySet()));
        }
        UUID id = parse(record, "ce_id", UUID::fromString);
        String consumerGroup = KafkaUtils.getConsumerGroupId();
        if (consumerGroup == null) {
            throw new IllegalStateException(
                    "No consumer group on this thread; dispatch from a @KafkaListener method");
        }
        dispatch(route, record, type, version, id, consumerGroup);
    }

    private <T> void dispatch(
            Route<T> route,
            ConsumerRecord<String, String> record,
            String type,
            int version,
            UUID id,
            String consumerGroup) {
        ConsumedEvent<T> event =
                new ConsumedEvent<>(
                        id,
                        type,
                        version,
                        requiredHeader(record, "ce_subject"),
                        time(record),
                        payload(record, route.payloadType(), type, version));
        run(route.handler(), event, consumerGroup);
    }

    /**
     * Prepares outside the transaction, then records and handles inside it. A database failure
     * leaves without its message (ADR-0007); see {@link EventFailures}.
     */
    private <T, P> void run(
            PreparedEventHandler<T, P> handler, ConsumedEvent<T> event, String consumerGroup) {
        try {
            prepareAndHandle(handler, event, consumerGroup);
        } catch (RuntimeException e) {
            throw EventFailures.sanitize(e, constraints);
        }
    }

    private <T, P> void prepareAndHandle(
            PreparedEventHandler<T, P> handler, ConsumedEvent<T> event, String consumerGroup) {
        P prepared = handler.prepare(event);
        transaction.executeWithoutResult(
                status -> {
                    if (inbox.recordFirstDelivery(consumerGroup, event.id())) {
                        handler.handle(event, prepared);
                    } else {
                        log.debug(
                                "Skipping {} {}: already processed by {}",
                                event.type(),
                                event.id(),
                                consumerGroup);
                    }
                });
    }

    private <T> T payload(
            ConsumerRecord<String, String> record, Class<T> payloadType, String type, int version) {
        if (record.value() == null) {
            throw new NonRetryableEventException("%s v%d has no payload".formatted(type, version));
        }
        T payload;
        try {
            payload = jsonMapper.readValue(record.value(), payloadType);
        } catch (JacksonException e) {
            // The message names the field, never its value: payloads carry no PII, but stay safe.
            throw new NonRetryableEventException(
                    "%s v%d does not deserialize as %s: %s"
                            .formatted(
                                    type,
                                    version,
                                    payloadType.getSimpleName(),
                                    e.getOriginalMessage()));
        }
        Set<ConstraintViolation<T>> violations = validator.validate(payload);
        if (!violations.isEmpty()) {
            throw new NonRetryableEventException(
                    "%s v%d is invalid: %s"
                            .formatted(
                                    type,
                                    version,
                                    violations.stream()
                                            .map(v -> v.getPropertyPath() + " " + v.getMessage())
                                            .sorted()
                                            .collect(Collectors.joining(", "))));
        }
        return payload;
    }

    /** Optional, since a record need not carry it; malformed is never right. */
    private static OffsetDateTime time(ConsumerRecord<?, ?> record) {
        Header header = record.headers().lastHeader("ce_time");
        if (header == null || header.value() == null) {
            return null;
        }
        return parse(record, "ce_time", OffsetDateTime::parse);
    }

    private static String requiredHeader(ConsumerRecord<?, ?> record, String name) {
        Header header = record.headers().lastHeader(name);
        if (header == null || header.value() == null) {
            throw new NonRetryableEventException("Missing header " + name);
        }
        return new String(header.value(), StandardCharsets.UTF_8);
    }

    private static <V> V parse(
            ConsumerRecord<?, ?> record, String name, Function<String, V> parser) {
        String value = requiredHeader(record, name);
        try {
            return parser.apply(value);
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw new NonRetryableEventException("Malformed header " + name + ": " + value, e);
        }
    }

    private record Route<T>(Class<T> payloadType, PreparedEventHandler<T, ?> handler) {}

    /** A one-step handler is a two-step one with nothing to prepare. */
    private record Unprepared<T>(EventHandler<T> handler) implements PreparedEventHandler<T, Void> {

        @Override
        public Void prepare(ConsumedEvent<T> event) {
            return null;
        }

        @Override
        public void handle(ConsumedEvent<T> event, Void prepared) {
            handler.handle(event);
        }
    }

    /** Collects the handled types and versions; see {@link EventDispatcher}. */
    public static final class Builder {

        private final Map<String, Map<Integer, Route<?>>> routes = new HashMap<>();
        private final Inbox inbox;
        private final JsonMapper jsonMapper;
        private final Validator validator;
        private final TransactionTemplate transaction;
        private final ConstraintRegistry constraints;

        Builder(
                Inbox inbox,
                JsonMapper jsonMapper,
                Validator validator,
                TransactionTemplate transaction,
                ConstraintRegistry constraints) {
            this.inbox = inbox;
            this.jsonMapper = jsonMapper;
            this.validator = validator;
            this.transaction = transaction;
            this.constraints = constraints;
        }

        /**
         * Handles one version of a type. Register every version still in flight; any other version
         * of the type goes to the DLT.
         */
        public <T> Builder on(
                String type, int version, Class<T> payloadType, EventHandler<T> handler) {
            return route(type, version, new Route<>(payloadType, new Unprepared<>(handler)));
        }

        /**
         * Handles one version of a type in two steps, preparing outside the transaction; see {@link
         * PreparedEventHandler}. Same rules as {@link #on}.
         */
        public <T> Builder onPrepared(
                String type,
                int version,
                Class<T> payloadType,
                PreparedEventHandler<T, ?> handler) {
            return route(type, version, new Route<>(payloadType, handler));
        }

        private Builder route(String type, int version, Route<?> route) {
            Route<?> previous =
                    routes.computeIfAbsent(type, t -> new HashMap<>()).putIfAbsent(version, route);
            if (previous != null) {
                throw new IllegalArgumentException(
                        "%s v%d already has a handler".formatted(type, version));
            }
            return this;
        }

        public EventDispatcher build() {
            Map<String, Map<Integer, Route<?>>> copy = new HashMap<>();
            routes.forEach((type, versions) -> copy.put(type, Map.copyOf(versions)));
            return new EventDispatcher(Map.copyOf(copy), this);
        }
    }
}
