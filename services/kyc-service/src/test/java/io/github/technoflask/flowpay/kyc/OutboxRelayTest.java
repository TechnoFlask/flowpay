package io.github.technoflask.flowpay.kyc;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.function.Predicate;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * The outbox relay end to end (issue #7): {@link Outbox} writes in the kyc database, the connector
 * registered from {@code infra/debezium/kyc.json} relays through Debezium, and the event is read
 * back from Kafka. Container images match {@code infra/compose.yaml}.
 */
@SpringBootTest
@AutoConfigureTracing
class OutboxRelayTest {

    private static final String TOPIC = "flowpay.kyc.application";
    private static final String CONNECTOR = "kyc-outbox";
    private static final double MEGABYTE = 1024 * 1024;

    private static final KafkaContainer KAFKA =
            new KafkaContainer("apache/kafka-native:4.3.1")
                    .withNetwork(ServicePostgres.NETWORK)
                    .withListener("kafka:19092")
                    // As in compose: every topic must be listed in infra/kafka/topics.txt.
                    .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false");

    private static final GenericContainer<?> CONNECT =
            new GenericContainer<>("quay.io/debezium/connect:3.7.0.Final")
                    .withNetwork(ServicePostgres.NETWORK)
                    .withEnv(
                            Map.ofEntries(
                                    Map.entry("BOOTSTRAP_SERVERS", "kafka:19092"),
                                    Map.entry("GROUP_ID", "flowpay-connect"),
                                    Map.entry("CONFIG_STORAGE_TOPIC", "_connect-configs"),
                                    Map.entry("OFFSET_STORAGE_TOPIC", "_connect-offsets"),
                                    Map.entry("STATUS_STORAGE_TOPIC", "_connect-status"),
                                    Map.entry("CONNECT_CONFIG_STORAGE_REPLICATION_FACTOR", "1"),
                                    Map.entry("CONNECT_OFFSET_STORAGE_REPLICATION_FACTOR", "1"),
                                    Map.entry("CONNECT_STATUS_STORAGE_REPLICATION_FACTOR", "1"),
                                    Map.entry("CONNECT_PLUGIN_DISCOVERY", "service_load"),
                                    // The image's own variable; it overrides CONNECT_*.
                                    Map.entry("OFFSET_FLUSH_INTERVAL_MS", "10000"),
                                    Map.entry("CONNECT_CONFIG_PROVIDERS", "env"),
                                    Map.entry(
                                            "CONNECT_CONFIG_PROVIDERS_ENV_CLASS",
                                            "org.apache.kafka.common.config.provider"
                                                    + ".EnvVarConfigProvider"),
                                    Map.entry("KYC_DEBEZIUM_PASSWORD", "kyc_debezium")))
                    .withExposedPorts(8083)
                    .waitingFor(Wait.forHttp("/connectors").forStatusCode(200))
                    .withStartupTimeout(Duration.ofMinutes(3))
                    .dependsOn(KAFKA);

    private static boolean relayRunning;
    private static UUID snapshotAggregateId;
    private static UUID snapshotEventId;

    @Autowired private Outbox outbox;
    @Autowired private TransactionTemplate transaction;
    @Autowired private Tracer tracer;
    @Autowired private DSLContext dsl;
    @Autowired private MeterRegistry meterRegistry;
    @Autowired private JsonMapper jsonMapper;

    record TestPayload(String note) {}

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
    }

    /**
     * Starts the relay once, after the application context has run Flyway: the connector needs the
     * publication the migration creates.
     */
    @BeforeEach
    void startRelay() throws Exception {
        if (relayRunning) {
            return;
        }
        CONNECT.start();
        createTopics();
        snapshotAggregateId = UUID.randomUUID();
        snapshotEventId =
                transaction.execute(
                        status ->
                                outbox.append(
                                        event(snapshotAggregateId, new TestPayload("earlier"))));
        registerConnector();
        await().atMost(Duration.ofMinutes(2))
                .pollInterval(Duration.ofSeconds(1))
                .until(
                        () ->
                                connectorStatus()
                                        .contains("\"tasks\":[{\"id\":0,\"state\":\"RUNNING\""));
        // Debezium creates the slot on start; streaming begins once it has a confirmed position.
        await().atMost(Duration.ofMinutes(1))
                .pollInterval(Duration.ofMillis(500))
                .until(() -> Double.isFinite(slotLagGauge()));
        relayRunning = true;
    }

    @Test
    @SuppressWarnings("try") // The span scope is used for its side effect only.
    void committedEventIsPublishedWithItsKeyAndCloudEventsHeaders() {
        UUID aggregateId = UUID.randomUUID();
        Span span = tracer.nextSpan().name("submit-kyc").start();
        UUID eventId;
        try (Tracer.SpanInScope ignored = tracer.withSpan(span)) {
            eventId =
                    transaction.execute(
                            status -> outbox.append(event(aggregateId, new TestPayload("hello"))));
        } finally {
            span.end();
        }

        ConsumerRecord<String, String> record = consumeEvent(eventId);

        assertThat(record.topic()).isEqualTo(TOPIC);
        assertThat(record.key()).isEqualTo(aggregateId.toString());
        assertThat(jsonMapper.readTree(record.value()))
                .isEqualTo(jsonMapper.readTree("{\"note\":\"hello\"}"));
        assertThat(header(record, "ce_id")).contains(eventId.toString());
        assertThat(header(record, "ce_type")).contains("flowpay.kyc.TestEvent");
        assertThat(header(record, "ce_eventversion")).contains("1");
        assertThat(header(record, "ce_subject")).contains(aggregateId.toString());
        assertThat(header(record, "ce_source")).contains("/flowpay/kyc");
        assertThat(header(record, "ce_specversion")).contains("1.0");
        assertThat(header(record, "content-type")).contains("application/json");
        assertThat(header(record, "ce_time")).hasValueSatisfying(OffsetDateTime::parse);
        // The trace started by the producer continues through the relay.
        assertThat(header(record, "traceparent"))
                .hasValueSatisfying(
                        traceparent ->
                                assertThat(traceparent)
                                        .startsWith("00-" + span.context().traceId() + "-"));
        // Kept after relaying, so a re-snapshot could publish it again.
        assertThat(dsl.fetchExists(dsl.selectFrom("outbox").where("id = ?", eventId))).isTrue();
    }

    @Test
    void rowWrittenBeforeTheConnectorStartedIsPublishedFromTheSnapshot() {
        // The recovery path for a lost slot or lost offsets: the snapshot reads retained rows,
        // and the Event Router relays them like streamed inserts.
        ConsumerRecord<String, String> record = consumeEvent(snapshotEventId);

        assertThat(record.key()).isEqualTo(snapshotAggregateId.toString());
        assertThat(header(record, "ce_type")).contains("flowpay.kyc.TestEvent");
        assertThat(header(record, "ce_specversion")).contains("1.0");
        assertThat(header(record, "ce_source")).contains("/flowpay/kyc");
    }

    @Test
    void rolledBackEventIsNotPublished() {
        UUID aggregateId = UUID.randomUUID();
        UUID rolledBack =
                transaction.execute(
                        status -> {
                            UUID id = outbox.append(event(aggregateId, new TestPayload("undone")));
                            status.setRollbackOnly();
                            return id;
                        });
        // Same aggregate, so same partition: the rolled-back event would arrive before this one.
        UUID committed =
                transaction.execute(
                        status -> outbox.append(event(aggregateId, new TestPayload("done"))));

        List<ConsumerRecord<String, String>> records = consumeUntil(hasEventId(committed));

        assertThat(records).noneMatch(hasEventId(rolledBack));
    }

    @Test
    void appendOutsideATransactionFails() {
        OutboxEvent event = event(UUID.randomUUID(), new TestPayload("orphan"));

        assertThatThrownBy(() -> outbox.append(event))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    @Test
    void replicationSlotLagIsPublished() {
        assertThat(slotLagGauge()).isFinite().isGreaterThanOrEqualTo(0);
    }

    @Test
    void quietSlotKeepsUpWithWalWrittenElsewhere() {
        // WAL is per server: another database's writes reach the slot with no outbox event to
        // confirm. Without heartbeats the slot would retain all of it until the next event.
        ServicePostgres.executeAsSuperuser(
                """
                DROP TABLE IF EXISTS wal_churn;
                CREATE TABLE wal_churn AS
                    SELECT g, md5(g::text) AS filler FROM generate_series(1, 200000) g;
                """);
        assertThat(slotLagGauge()).isGreaterThan(MEGABYTE * 8);

        await().atMost(Duration.ofMinutes(1))
                .pollInterval(Duration.ofSeconds(1))
                .until(() -> slotLagGauge() < MEGABYTE);
    }

    private static OutboxEvent event(UUID aggregateId, TestPayload payload) {
        return new OutboxEvent("application", aggregateId, "flowpay.kyc.TestEvent", 1, payload);
    }

    private double slotLagGauge() {
        return meterRegistry
                .get("flowpay.outbox.replication.slot.lag")
                .tag("slot", "kyc_outbox_slot")
                .gauge()
                .value();
    }

    /** Reads the topic from the start until a record matches; returns everything read. */
    private static List<ConsumerRecord<String, String>> consumeUntil(
            Predicate<ConsumerRecord<String, String>> last) {
        Properties config = new Properties();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, "outbox-relay-test-" + UUID.randomUUID());
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        List<ConsumerRecord<String, String>> records = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer =
                new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(TOPIC));
            await().atMost(Duration.ofMinutes(1))
                    .until(
                            () -> {
                                consumer.poll(Duration.ofMillis(500)).forEach(records::add);
                                return records.stream().anyMatch(last);
                            });
        }
        return records;
    }

    /** Reads the topic from the start until the event's record arrives; returns that record. */
    private static ConsumerRecord<String, String> consumeEvent(UUID eventId) {
        return consumeUntil(hasEventId(eventId)).stream()
                .filter(hasEventId(eventId))
                .findFirst()
                .orElseThrow();
    }

    private static Predicate<ConsumerRecord<String, String>> hasEventId(UUID eventId) {
        return record -> header(record, "ce_id").filter(eventId.toString()::equals).isPresent();
    }

    private static Optional<String> header(ConsumerRecord<?, ?> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null || header.value() == null
                ? Optional.empty()
                : Optional.of(new String(header.value(), UTF_8));
    }

    /** Creates the topics in {@code infra/kafka/topics.txt}, as compose's topic-init does. */
    private static void createTopics() throws IOException, InterruptedException {
        List<NewTopic> topics =
                Files.readAllLines(ServicePostgres.infraDir().resolve("kafka/topics.txt"), UTF_8)
                        .stream()
                        .map(String::strip)
                        .filter(line -> !line.isEmpty() && !line.startsWith("#"))
                        .map(topic -> new NewTopic(topic, 3, (short) 1))
                        .toList();
        try (Admin admin =
                Admin.create(
                        Map.of(
                                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG,
                                KAFKA.getBootstrapServers()))) {
            admin.createTopics(topics).all().get();
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof TopicExistsException)) {
                throw new IllegalStateException(e.getCause());
            }
        }
    }

    private static void registerConnector() throws IOException, InterruptedException {
        String config =
                Files.readString(ServicePostgres.infraDir().resolve("debezium/kyc.json"), UTF_8);
        HttpResponse<String> response =
                http(
                        HttpRequest.newBuilder(connectUri("/connectors/" + CONNECTOR + "/config"))
                                .header("Content-Type", "application/json")
                                .PUT(HttpRequest.BodyPublishers.ofString(config)));
        assertThat(response.statusCode()).as(response.body()).isIn(200, 201);
    }

    private static String connectorStatus() throws IOException, InterruptedException {
        return http(HttpRequest.newBuilder(connectUri("/connectors/" + CONNECTOR + "/status"))
                        .GET())
                .body();
    }

    private static HttpResponse<String> http(HttpRequest.Builder request)
            throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newHttpClient()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    private static URI connectUri(String path) {
        return URI.create(
                "http://%s:%d%s".formatted(CONNECT.getHost(), CONNECT.getMappedPort(8083), path));
    }
}
