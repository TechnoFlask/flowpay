package io.github.technoflask.flowpay.kyc.application.api;

import static io.github.technoflask.flowpay.kyc.jooq.tables.Outbox.OUTBOX;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.contracts.events.kyc.KycRejected;
import io.github.technoflask.flowpay.contracts.events.kyc.KycVerified;
import io.github.technoflask.flowpay.kyc.application.registry.IdentityRegistryUnavailableException;
import io.github.technoflask.flowpay.kyc.application.usecase.KycApplicationSubmitted;
import io.github.technoflask.flowpay.kyc.application.usecase.SubmitKycApplication;
import io.github.technoflask.flowpay.kyc.jooq.tables.records.OutboxRecord;
import io.github.technoflask.flowpay.platform.testing.ServiceKafka;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ThreadLocalRandom;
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
import org.jooq.Record2;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.function.SingletonSupplier;
import tools.jackson.databind.ObjectMapper;

/**
 * The acceptance criteria of #10, end to end through Kafka with the real registry simulator: a
 * {@code KycApplicationSubmitted} record in, the decided application and its outbox event out.
 *
 * <p>There is no Debezium in tests, so the application is submitted through the use case (which
 * writes the evidence) and its record is sent by hand, as Debezium would send it. PANs and
 * Customers are random per test: Verified rows outlive a test and their PANs stay taken.
 */
@SpringBootTest(
        properties = {
            "flowpay.kafka.retry.initial-interval=50ms",
            "flowpay.kafka.retry.max-interval=100ms",
            "flowpay.kyc.identity-registry.simulator.min-latency=0ms",
            "flowpay.kyc.identity-registry.simulator.max-latency=0ms",
            "flowpay.kyc.identity-registry.resilience.initial-backoff=1ms"
        })
class VerifyKycApplicationAcceptanceTest {

    private static final String TOPIC = KycApplicationEventListener.TOPIC;
    private static final String DLT = TOPIC + ".DLT";
    private static final Duration WAIT = Duration.ofSeconds(30);

    private static final Supplier<KafkaProducer<String, String>> PRODUCER =
            SingletonSupplier.of(
                    () ->
                            new KafkaProducer<>(
                                    Map.of(
                                            ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
                                            ServiceKafka.bootstrapServers()),
                                    new StringSerializer(),
                                    new StringSerializer()));

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
        ServiceKafka.register(registry);
        ServiceKafka.createTopics(TOPIC, DLT);
    }

    @Autowired private SubmitKycApplication submit;
    @Autowired private DSLContext dsl;
    @Autowired private ObjectMapper json;

    @Test
    void anOrdinaryPanIsVerifiedAndAnnouncedWithIdsAndTimeOnly() {
        UUID customer = UUID.randomUUID();
        UUID application = submitted(customer, pan('A'));

        send(application, customer, UUID.randomUUID());
        await().atMost(WAIT).until(() -> !decisions(application).isEmpty());

        assertThat(state(application)).isEqualTo(new State("VERIFIED", null));
        List<OutboxRecord> decisions = decisions(application);
        assertThat(decisions)
                .singleElement()
                .satisfies(e -> assertThat(e.getType()).isEqualTo(KycVerified.TYPE));
        Map<String, Object> payload = payload(decisions.getFirst());
        assertThat(payload).containsOnlyKeys("customerId", "verifiedAt");
        assertThat(payload.get("customerId")).isEqualTo(customer.toString());
    }

    @Test
    void aPanEndingInZIsRejectedAsAnIdentityMismatch() {
        UUID customer = UUID.randomUUID();
        UUID application = submitted(customer, pan('Z'));

        send(application, customer, UUID.randomUUID());
        await().atMost(WAIT).until(() -> !decisions(application).isEmpty());

        assertThat(state(application)).isEqualTo(new State("REJECTED", "IDENTITY_MISMATCH"));
        List<OutboxRecord> decisions = decisions(application);
        assertThat(decisions)
                .singleElement()
                .satisfies(e -> assertThat(e.getType()).isEqualTo(KycRejected.TYPE));
        Map<String, Object> payload = payload(decisions.getFirst());
        // No reason: DUPLICATE_PAN must never reach a shared topic (#10 Q2).
        assertThat(payload).containsOnlyKeys("customerId", "rejectedAt");
    }

    @Test
    void anUnreachableRegistryLeavesTheApplicationSubmittedAndDeadLettersTheEvent() {
        UUID customer = UUID.randomUUID();
        UUID application = submitted(customer, "ABCP" + letter() + "9999A");
        UUID event = UUID.randomUUID();

        send(application, customer, event);
        await().atMost(WAIT).until(() -> deadLetter(event).isPresent());

        assertThat(state(application)).isEqualTo(new State("SUBMITTED", null));
        assertThat(decisions(application)).isEmpty();
        assertThat(header(deadLetter(event).orElseThrow(), "kafka_dlt-exception-cause-fqcn"))
                .contains(IdentityRegistryUnavailableException.class.getName());
    }

    @Test
    void redeliveriesAndLaterEventsForADecidedApplicationDecideOnce() {
        UUID customer = UUID.randomUUID();
        UUID application = submitted(customer, pan('B'));
        UUID event = UUID.randomUUID();

        send(application, customer, event);
        send(application, customer, event);
        // A new event ID for the same, by then decided, application (a DLT re-drive, say). Same
        // key, same partition: once it is in the inbox, both earlier records have been handled.
        UUID later = UUID.randomUUID();
        send(application, customer, later);
        await().atMost(WAIT).until(() -> handled(later));

        assertThat(state(application)).isEqualTo(new State("VERIFIED", null));
        assertThat(decisions(application)).hasSize(1);
    }

    private UUID submitted(UUID customer, String pan) {
        SubmitKycApplication.Result result =
                submit.handle(
                        new SubmitKycApplication.Command(
                                customer, "Ananya Verma", LocalDate.of(1990, 4, 12), pan));
        assertThat(result).isInstanceOf(SubmitKycApplication.Submitted.class);
        return ((SubmitKycApplication.Submitted) result).application().id();
    }

    /**
     * A random ordinary PAN: digits never 0000 or 9999, so the simulator's rules turn on the last
     * letter.
     */
    private static String pan(char last) {
        int digits = ThreadLocalRandom.current().nextInt(1000, 9000);
        return "ABCP" + letter() + digits + last;
    }

    private static char letter() {
        return (char) ('A' + ThreadLocalRandom.current().nextInt(26));
    }

    /** Sends the record Debezium would: keyed by the application, CloudEvents headers. */
    private static void send(UUID application, UUID customer, UUID eventId) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(
                        TOPIC,
                        application.toString(),
                        """
                        {"applicationId": "%s", "customerId": "%s"}
                        """
                                .formatted(application, customer));
        record.headers()
                .add("ce_id", eventId.toString().getBytes(UTF_8))
                .add("ce_type", KycApplicationSubmitted.TYPE.getBytes(UTF_8))
                .add("ce_eventversion", "1".getBytes(UTF_8))
                .add("ce_subject", application.toString().getBytes(UTF_8));
        try {
            PRODUCER.get().send(record).get();
        } catch (ExecutionException e) {
            throw new IllegalStateException(e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    record State(String status, String rejectionReason) {}

    private State state(UUID application) {
        Record2<Object, Object> row =
                dsl.select(
                                org.jooq.impl.DSL.field("status"),
                                org.jooq.impl.DSL.field("rejection_reason"))
                        .from("kyc_application")
                        .where("id = ?", application)
                        .fetchOne();
        return new State((String) row.value1(), (String) row.value2());
    }

    /** The decision events written for the application. */
    private List<OutboxRecord> decisions(UUID application) {
        return dsl.selectFrom(OUTBOX)
                .where(OUTBOX.AGGREGATE_ID.eq(application))
                .and(OUTBOX.TYPE.in(KycVerified.TYPE, KycRejected.TYPE))
                .fetch();
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> payload(OutboxRecord event) {
        return json.readValue(event.getPayload().data(), Map.class);
    }

    private boolean handled(UUID eventId) {
        return dsl.fetchExists(
                dsl.selectOne()
                        .from("inbox")
                        .where(
                                "consumer_group = ? AND event_id = ?",
                                KycApplicationEventListener.GROUP,
                                eventId));
    }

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
