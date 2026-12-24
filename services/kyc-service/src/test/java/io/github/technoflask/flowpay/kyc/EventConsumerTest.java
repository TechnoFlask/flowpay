package io.github.technoflask.flowpay.kyc;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.DatabaseEventException;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import io.github.technoflask.flowpay.platform.events.NonRetryableEventException;
import io.github.technoflask.flowpay.platform.events.PreparedEventHandler;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import io.github.technoflask.flowpay.platform.testing.ServiceKafka;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.function.SingletonSupplier;

/**
 * Event consumption through the platform (issue #8): a {@code @KafkaListener} dispatching with an
 * {@link EventDispatcher}, against Kafka and the kyc database. The handler's side effect is an
 * outbox row, as a real handler's would be, so the test counts rows.
 *
 * <p>All records of a test share one key, so they share a partition and arrive in order: once the
 * last one's side effect is there, every earlier one has been dealt with.
 */
@SpringBootTest(
        properties = {
            "flowpay.kafka.retry.initial-interval=50ms",
            "flowpay.kafka.retry.max-interval=100ms"
        })
@AutoConfigureTracing
@ExtendWith(OutputCaptureExtension.class)
class EventConsumerTest {

    private static final String TOPIC = "flowpay.test.events";
    private static final String DLT = TOPIC + ".DLT";
    private static final String GROUP = "kyc-service.event-consumer-test";
    private static final String NOTED = "flowpay.test.Noted";
    private static final String PREPARED = "flowpay.test.Prepared";
    private static final String LEAKED_PAN = "ABCDE1234F";

    private static final Supplier<KafkaProducer<String, String>> PRODUCER =
            SingletonSupplier.of(
                    () ->
                            new KafkaProducer<>(
                                    Map.of(
                                            ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                            ServiceKafka.bootstrapServers()),
                                    new StringSerializer(),
                                    new StringSerializer()));

    @Autowired private DSLContext dsl;
    @Autowired private Handler handler;
    @Autowired private PreparedHandler preparedHandler;

    record Noted(@NotBlank String note) {}

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
        ServiceKafka.register(registry);
        ServiceKafka.createTopics(TOPIC, DLT);
    }

    @TestConfiguration
    static class Listener {

        @Bean
        Handler handler(Outbox outbox, Tracer tracer) {
            return new Handler(outbox, tracer);
        }

        @Bean
        PreparedHandler preparedHandler(Outbox outbox) {
            return new PreparedHandler(outbox);
        }

        @Bean
        EventDispatcher testDispatcher(
                EventDispatchers dispatchers, Handler handler, PreparedHandler preparedHandler) {
            return dispatchers
                    .builder()
                    .on(NOTED, 1, Noted.class, handler::handle)
                    .onPrepared(PREPARED, 1, Noted.class, preparedHandler)
                    .build();
        }

        @Bean
        TestListener testListener(EventDispatcher testDispatcher) {
            return new TestListener(testDispatcher);
        }
    }

    /** What a service's listener looks like. */
    static class TestListener {

        private final EventDispatcher dispatcher;

        TestListener(EventDispatcher dispatcher) {
            this.dispatcher = dispatcher;
        }

        @KafkaListener(topics = TOPIC, groupId = GROUP)
        public void onEvent(ConsumerRecord<String, String> record) {
            dispatcher.dispatch(record);
        }
    }

    /**
     * Writes an outbox row per handled event, keyed by the record key. A note of {@code
     * fail-always} or {@code fail-twice} throws a transient database error on every attempt or on
     * the first two.
     */
    static class Handler {

        final Map<UUID, AtomicInteger> attempts = new ConcurrentHashMap<>();
        final Map<UUID, String> traceIds = new ConcurrentHashMap<>();
        private final Outbox outbox;
        private final Tracer tracer;

        Handler(Outbox outbox, Tracer tracer) {
            this.outbox = outbox;
            this.tracer = tracer;
        }

        void handle(ConsumedEvent<Noted> event) {
            int attempt =
                    attempts.computeIfAbsent(event.id(), id -> new AtomicInteger())
                            .incrementAndGet();
            Span span = tracer.currentSpan();
            if (span != null) {
                traceIds.put(event.id(), span.context().traceId());
            }
            String note = event.payload().note();
            if (note.equals("fail-always") || (note.equals("fail-twice") && attempt <= 2)) {
                // Database messages can carry row values (ADR-0007), so this one carries a PAN.
                throw new TransientDataAccessResourceException(
                        "Database unavailable; Key (pan)=(" + LEAKED_PAN + ")");
            }
            outbox.append(
                    new OutboxEvent(
                            "application",
                            UUID.fromString(event.subject()),
                            "flowpay.test.Handled",
                            1,
                            Map.of("eventId", event.id().toString())));
        }
    }

    /**
     * Prepares outside any transaction (where a slow external call belongs), then handles inside
     * the inbox transaction with what it prepared. A note of {@code prepare-fails} throws a
     * transient failure while preparing.
     */
    static class PreparedHandler implements PreparedEventHandler<Noted, String> {

        final Map<UUID, AtomicInteger> prepares = new ConcurrentHashMap<>();
        final Map<UUID, AtomicInteger> handles = new ConcurrentHashMap<>();
        final Map<UUID, Boolean> preparedInTransaction = new ConcurrentHashMap<>();
        final Map<UUID, Boolean> handledInTransaction = new ConcurrentHashMap<>();
        private final Outbox outbox;

        PreparedHandler(Outbox outbox) {
            this.outbox = outbox;
        }

        @Override
        public String prepare(ConsumedEvent<Noted> event) {
            prepares.computeIfAbsent(event.id(), id -> new AtomicInteger()).incrementAndGet();
            preparedInTransaction.put(
                    event.id(), TransactionSynchronizationManager.isActualTransactionActive());
            if (event.payload().note().equals("prepare-fails")) {
                throw new IllegalStateException("External system unavailable");
            }
            return "prepared:" + event.payload().note();
        }

        @Override
        public void handle(ConsumedEvent<Noted> event, String prepared) {
            handles.computeIfAbsent(event.id(), id -> new AtomicInteger()).incrementAndGet();
            handledInTransaction.put(
                    event.id(), TransactionSynchronizationManager.isActualTransactionActive());
            outbox.append(
                    new OutboxEvent(
                            "application",
                            UUID.fromString(event.subject()),
                            "flowpay.test.Handled",
                            1,
                            Map.of("eventId", event.id().toString(), "prepared", prepared)));
        }
    }

    @Test
    void aPreparedHandlerPreparesOutsideTheTransactionAndHandlesInsideIt() {
        UUID key = UUID.randomUUID();
        UUID event = send(key, UUID.randomUUID(), PREPARED, "1", "{\"note\":\"hello\"}");
        sendAndAwaitHandled(key);

        assertThat(preparedHandler.preparedInTransaction.get(event)).isFalse();
        assertThat(preparedHandler.handledInTransaction.get(event)).isTrue();
        assertThat(
                        dsl.fetchValue(
                                "SELECT payload ->> 'prepared' FROM outbox"
                                        + " WHERE payload ->> 'eventId' = ?",
                                event.toString()))
                .isEqualTo("prepared:hello");
    }

    /** Preparing may repeat on a redelivery (it must be safe to); handling still happens once. */
    @Test
    void aPreparedEventDeliveredTwiceIsHandledOnce() {
        UUID key = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        send(key, event, PREPARED, "1", "{\"note\":\"twice\"}");
        send(key, event, PREPARED, "1", "{\"note\":\"twice\"}");
        sendAndAwaitHandled(key);

        assertThat(sideEffects(key, event)).isEqualTo(1);
        assertThat(preparedHandler.handles.get(event)).hasValue(1);
        assertThat(preparedHandler.prepares.get(event)).hasValue(2);
    }

    @Test
    void aFailureWhilePreparingIsRetriedThenSentToTheDlt() {
        UUID key = UUID.randomUUID();
        UUID failing = send(key, UUID.randomUUID(), PREPARED, "1", "{\"note\":\"prepare-fails\"}");
        sendAndAwaitHandled(key);

        assertThat(preparedHandler.prepares.get(failing)).hasValue(5);
        assertThat(preparedHandler.handles).doesNotContainKey(failing);
        assertThat(header(deadLetter(failing).orElseThrow(), "kafka_dlt-exception-cause-fqcn"))
                .contains(IllegalStateException.class.getName());
    }

    @Test
    void anEventDeliveredTwiceHasItsSideEffectOnce() {
        UUID key = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        send(key, event, NOTED, "1", "{\"note\":\"first\"}");
        send(key, event, NOTED, "1", "{\"note\":\"first\"}");
        UUID last = sendAndAwaitHandled(key);

        assertThat(sideEffects(key, event)).isEqualTo(1);
        assertThat(handler.attempts.get(event)).hasValue(1);
        assertThat(sideEffects(key, last)).isEqualTo(1);
    }

    @Test
    void poisonEventsGoToTheDltAtOnceAndLaterEventsStillFlow(CapturedOutput output) {
        UUID key = UUID.randomUUID();
        UUID notJson = send(key, UUID.randomUUID(), NOTED, "1", "not json");
        UUID invalid = send(key, UUID.randomUUID(), NOTED, "1", "{\"note\":\"\"}");
        UUID unknownVersion = send(key, UUID.randomUUID(), NOTED, "2", "{\"note\":\"v2\"}");
        UUID malformedVersion = send(key, UUID.randomUUID(), NOTED, "one", "{\"note\":\"x\"}");
        sendAndAwaitHandled(key);

        for (UUID poison : List.of(notJson, invalid, unknownVersion, malformedVersion)) {
            ConsumerRecord<String, String> deadLetter = deadLetter(poison).orElseThrow();
            assertThat(header(deadLetter, "kafka_dlt-exception-cause-fqcn"))
                    .contains(NonRetryableEventException.class.getName());
            assertThat(header(deadLetter, "kafka_dlt-original-topic")).contains(TOPIC);
            assertThat(header(deadLetter, "kafka_dlt-original-consumer-group")).contains(GROUP);
            assertThat(deadLetter.key()).isEqualTo(key.toString());
            assertThat(handler.attempts).doesNotContainKey(poison);
            assertThat(alerts(output, poison))
                    .singleElement(as(STRING))
                    .contains(NonRetryableEventException.class.getName());
        }
    }

    @Test
    void anEventTypeWithoutAHandlerIsSkipped() {
        UUID key = UUID.randomUUID();
        UUID other = send(key, UUID.randomUUID(), "flowpay.test.Other", "1", "{}");
        sendAndAwaitHandled(key);

        assertThat(deadLetter(other)).isEmpty();
    }

    @Test
    void aTransientFailureIsRetriedThenSentToTheDlt(CapturedOutput output) {
        UUID key = UUID.randomUUID();
        UUID failing = send(key, UUID.randomUUID(), NOTED, "1", "{\"note\":\"fail-always\"}");
        sendAndAwaitHandled(key);

        assertThat(handler.attempts.get(failing)).hasValue(5);
        assertThat(sideEffects(key, failing)).isZero();
        ConsumerRecord<String, String> deadLetter = deadLetter(failing).orElseThrow();
        assertThat(header(deadLetter, "kafka_dlt-exception-cause-fqcn"))
                .contains(DatabaseEventException.class.getName());
        assertThat(header(deadLetter, "kafka_dlt-exception-message").orElseThrow())
                .contains(TransientDataAccessResourceException.class.getName())
                .doesNotContain(LEAKED_PAN);
        assertThat(header(deadLetter, "kafka_dlt-exception-stacktrace").orElseThrow())
                .doesNotContain(LEAKED_PAN);
        // Once, not per attempt, and with what someone needs to find and re-drive it.
        assertThat(alerts(output, failing))
                .singleElement(as(STRING))
                .contains(NOTED, key.toString(), GROUP, DLT)
                .contains(DatabaseEventException.class.getName())
                .doesNotContain(LEAKED_PAN);
    }

    @Test
    void aTransientFailureThatClearsIsHandledOnce(CapturedOutput output) {
        UUID key = UUID.randomUUID();
        UUID flaky = send(key, UUID.randomUUID(), NOTED, "1", "{\"note\":\"fail-twice\"}");
        sendAndAwaitHandled(key);

        assertThat(handler.attempts.get(flaky)).hasValue(3);
        assertThat(sideEffects(key, flaky)).isEqualTo(1);
        assertThat(deadLetter(flaky)).isEmpty();
        assertThat(alerts(output, flaky)).isEmpty();
    }

    @Test
    void theConsumerSpanContinuesTheProducersTrace() {
        UUID key = UUID.randomUUID();
        String traceId = UUID.randomUUID().toString().replace("-", "");
        ProducerRecord<String, String> record =
                record(key, UUID.randomUUID(), NOTED, "1", "{\"note\":\"traced\"}");
        record.headers()
                .add("traceparent", ("00-" + traceId + "-00f067aa0ba902b7-01").getBytes(UTF_8));
        UUID event = sendRecord(record);
        sendAndAwaitHandled(key);

        assertThat(handler.traceIds.get(event)).isEqualTo(traceId);
    }

    /** Sends a good event on the key and waits for its side effect; returns its ID. */
    private UUID sendAndAwaitHandled(UUID key) {
        UUID event = send(key, UUID.randomUUID(), NOTED, "1", "{\"note\":\"last\"}");
        await().atMost(Duration.ofSeconds(30)).until(() -> sideEffects(key, event) > 0);
        return event;
    }

    private UUID send(UUID key, UUID id, String type, String version, String payload) {
        return sendRecord(record(key, id, type, version, payload));
    }

    /**
     * Sends with a plain producer, as Debezium does: the service's KafkaTemplate would add a
     * traceparent of its own.
     */
    private static UUID sendRecord(ProducerRecord<String, String> record) {
        try {
            PRODUCER.get().send(record).get();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        return UUID.fromString(new String(record.headers().lastHeader("ce_id").value(), UTF_8));
    }

    private static ProducerRecord<String, String> record(
            UUID key, UUID id, String type, String version, String payload) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(TOPIC, key.toString(), payload);
        record.headers()
                .add("ce_id", id.toString().getBytes(UTF_8))
                .add("ce_type", type.getBytes(UTF_8))
                .add("ce_eventversion", version.getBytes(UTF_8))
                .add("ce_subject", key.toString().getBytes(UTF_8));
        return record;
    }

    /** The dead-letter alerts logged for an event. */
    private static List<String> alerts(CapturedOutput output, UUID event) {
        return output.getAll()
                .lines()
                .filter(line -> line.contains("Event " + event) && line.contains("was not handled"))
                .toList();
    }

    /** Side-effect rows written for an event. */
    private int sideEffects(UUID key, UUID event) {
        return dsl.fetchCount(
                dsl.selectFrom("outbox")
                        .where(
                                "aggregate_id = ? AND payload ->> 'eventId' = ?",
                                key,
                                event.toString()));
    }

    /** Reads the whole DLT for the event; every earlier record has been dead-lettered by now. */
    private static Optional<ConsumerRecord<String, String>> deadLetter(UUID event) {
        Map<String, Object> config =
                Map.of(
                        ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, ServiceKafka.bootstrapServers(),
                        ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            List<TopicPartition> partitions =
                    consumer.partitionsFor(DLT).stream()
                            .map(p -> new TopicPartition(DLT, p.partition()))
                            .toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> end = consumer.endOffsets(partitions);
            List<ConsumerRecord<String, String>> records = new ArrayList<>();
            while (partitions.stream().anyMatch(p -> consumer.position(p) < end.get(p))) {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
            }
            return records.stream()
                    .filter(r -> header(r, "ce_id").equals(Optional.of(event.toString())))
                    .findFirst();
        }
    }

    private static Optional<String> header(ConsumerRecord<?, ?> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? Optional.empty() : Optional.of(new String(header.value(), UTF_8));
    }
}
