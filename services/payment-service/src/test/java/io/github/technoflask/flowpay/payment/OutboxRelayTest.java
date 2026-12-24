package io.github.technoflask.flowpay.payment;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.contracts.events.payment.DisputeOpened;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeNews;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.dispute.usecase.AdvanceDispute;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.testing.ServiceKafka;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import tools.jackson.databind.json.JsonMapper;

/**
 * payment-service's outbox relay end to end (issue #65): a dispute recorded through {@link
 * AdvanceDispute}, relayed by the connector registered from {@code infra/debezium/payment.json},
 * read back from {@code flowpay.payment.dispute}. The relay itself (snapshots, rollbacks,
 * heartbeats) is the platform's and is tested in kyc-service; this checks payment's connector, its
 * publication and its grants. Container images match {@code infra/compose.yaml}.
 */
@SpringBootTest
class OutboxRelayTest {

    private static final String TOPIC = "flowpay.payment.dispute";
    private static final String CONNECTOR = "payment-outbox";

    private static final GenericContainer<?> CONNECT =
            new GenericContainer<>("quay.io/debezium/connect:3.7.0.Final")
                    .withNetwork(ServicePostgres.NETWORK)
                    .withEnv(
                            Map.ofEntries(
                                    Map.entry(
                                            "BOOTSTRAP_SERVERS",
                                            ServiceKafka.INTERNAL_BOOTSTRAP_SERVERS),
                                    Map.entry("GROUP_ID", "flowpay-connect"),
                                    Map.entry("CONFIG_STORAGE_TOPIC", "_connect-configs"),
                                    Map.entry("OFFSET_STORAGE_TOPIC", "_connect-offsets"),
                                    Map.entry("STATUS_STORAGE_TOPIC", "_connect-status"),
                                    Map.entry("CONNECT_CONFIG_STORAGE_REPLICATION_FACTOR", "1"),
                                    Map.entry("CONNECT_OFFSET_STORAGE_REPLICATION_FACTOR", "1"),
                                    Map.entry("CONNECT_STATUS_STORAGE_REPLICATION_FACTOR", "1"),
                                    Map.entry("CONNECT_PLUGIN_DISCOVERY", "service_load"),
                                    Map.entry("CONNECT_CONFIG_PROVIDERS", "env"),
                                    Map.entry(
                                            "CONNECT_CONFIG_PROVIDERS_ENV_CLASS",
                                            "org.apache.kafka.common.config.provider"
                                                    + ".EnvVarConfigProvider"),
                                    Map.entry("PAYMENT_DEBEZIUM_PASSWORD", "payment_debezium")))
                    .withExposedPorts(8083)
                    .waitingFor(Wait.forHttp("/connectors").forStatusCode(200))
                    .withStartupTimeout(Duration.ofMinutes(3));

    private static boolean relayRunning;

    @Autowired private AdvanceDispute advance;
    @Autowired private TopUpRepository topUps;
    @Autowired private MeterRegistry meterRegistry;
    @Autowired private JsonMapper jsonMapper;

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
        ServiceKafka.register(registry);
    }

    /** After {@link ServicePostgres#register} has migrated: the connector needs the publication. */
    @BeforeEach
    void startRelay() throws Exception {
        if (relayRunning) {
            return;
        }
        CONNECT.start();
        registerConnector();
        await().atMost(Duration.ofMinutes(2))
                .pollInterval(Duration.ofSeconds(1))
                .until(
                        () ->
                                connectorStatus()
                                        .contains("\"tasks\":[{\"id\":0,\"state\":\"RUNNING\""));
        await().atMost(Duration.ofMinutes(1))
                .pollInterval(Duration.ofMillis(500))
                .until(() -> Double.isFinite(slotLag()));
        relayRunning = true;
    }

    @Test
    void anOpenedDisputeReachesItsTopicKeyedByItsTopUp() {
        TopUp topUp = fundedTopUp();
        String disputeId = "du_" + UUID.randomUUID().toString().replace("-", "");

        advance.record(
                new DisputeNews(
                        disputeId,
                        topUp.paymentIntentId(),
                        topUp.id(),
                        new Money(new BigDecimal("300.00"), Currency.INR),
                        "fraudulent",
                        null,
                        DisputeStatus.OPEN,
                        Instant.parse("2026-11-20T09:00:00Z")));

        ConsumerRecord<String, String> record = consume(topUp.id());

        assertThat(record.topic()).isEqualTo(TOPIC);
        assertThat(jsonMapper.readTree(record.value()))
                .isEqualTo(
                        jsonMapper.readTree(
                                """
                                {"disputeId":"%s","amount":"300.00","currency":"INR"}
                                """
                                        .formatted(disputeId)));
        assertThat(header(record, "ce_type")).contains(DisputeOpened.TYPE);
        assertThat(header(record, "ce_eventversion")).contains("1");
        assertThat(header(record, "ce_subject")).contains(topUp.id().toString());
        assertThat(header(record, "ce_source")).contains("/flowpay/payment");
        assertThat(header(record, "ce_specversion")).contains("1.0");
        assertThat(header(record, "content-type")).contains("application/json");
        assertThat(header(record, "ce_id")).isPresent();
        assertThat(header(record, "ce_time")).hasValueSatisfying(OffsetDateTime::parse);
    }

    @Test
    void replicationSlotLagIsPublished() {
        assertThat(slotLag()).isFinite().isGreaterThanOrEqualTo(0);
    }

    private double slotLag() {
        return meterRegistry
                .get("flowpay.outbox.replication.slot.lag")
                .tag("slot", "payment_outbox_slot")
                .gauge()
                .value();
    }

    /** Reads the topic from the start until a record keyed by {@code key} arrives. */
    private static ConsumerRecord<String, String> consume(UUID key) {
        Properties config = new Properties();
        config.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, ServiceKafka.bootstrapServers());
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
                                return records.stream()
                                        .anyMatch(record -> key.toString().equals(record.key()));
                            });
        }
        return records.stream()
                .filter(record -> key.toString().equals(record.key()))
                .findFirst()
                .orElseThrow();
    }

    private static Optional<String> header(ConsumerRecord<?, ?> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null || header.value() == null
                ? Optional.empty()
                : Optional.of(new String(header.value(), UTF_8));
    }

    private TopUp fundedTopUp() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID id = UUID.randomUUID();
        TopUp funded =
                new TopUp(
                        id,
                        UUID.randomUUID(),
                        "key-" + id,
                        new Money(new BigDecimal("500.00"), Currency.INR),
                        TopUpState.FUNDED,
                        null,
                        "pi_" + id.toString().replace("-", ""),
                        null,
                        now,
                        now);
        topUps.insertIfKeyIsNew(funded);
        return funded;
    }

    private static void registerConnector() throws IOException, InterruptedException {
        String config =
                Files.readString(
                        ServicePostgres.infraDir().resolve("debezium/payment.json"), UTF_8);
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
