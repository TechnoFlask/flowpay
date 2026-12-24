package io.github.technoflask.flowpay.wallet.wallet.api;

import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Outbox.OUTBOX;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Wallet.WALLET;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.contracts.events.kyc.KycVerified;
import io.github.technoflask.flowpay.contracts.events.wallet.WalletProvisioned;
import io.github.technoflask.flowpay.platform.testing.ServiceKafka;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.util.function.SingletonSupplier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The acceptance criteria of #11 (with M2's status, Limit Tier and Main Balance), end to end: a
 * {@code KycVerified} record in (sent by hand, as Debezium would), the Wallet out through {@code
 * GET /v1/wallets/me} and the outbox. A forced Handle collision and concurrent provisioning are in
 * {@code ProvisionWalletTest}.
 */
@SpringBootTest(
        properties = {
            "flowpay.kafka.retry.initial-interval=50ms",
            "flowpay.kafka.retry.max-interval=100ms"
        })
@AutoConfigureMockMvc
class WalletAcceptanceTest {

    private static final String TOPIC = KycVerified.TOPIC;
    private static final Duration WAIT = Duration.ofSeconds(30);
    private static final TestTokens tokens = new TestTokens();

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
        ServicePostgres.register(registry, "wallet");
        ServiceKafka.register(registry);
        ServiceKafka.createTopics(TOPIC, TOPIC + ".DLT");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @Autowired private MockMvcTester mvc;
    @Autowired private DSLContext dsl;
    @Autowired private ObjectMapper json;

    @Test
    void aVerifiedCustomerGetsAWalletWithAHandle() {
        UUID customer = UUID.randomUUID();
        // Not provisioned yet: a 409 the app retries, not a 404 for a Wallet that never will be.
        assertThat(me(customer)).hasStatus(HttpStatus.CONFLICT);

        send(UUID.randomUUID(), UUID.randomUUID(), KycVerified.TYPE, customer);
        await().atMost(WAIT).until(() -> walletCount(customer) == 1);

        MvcTestResult found = me(customer);
        assertThat(found).hasStatus(HttpStatus.OK);
        JsonNode body = json.readTree(found.getResponse().getContentAsByteArray());
        assertThat(body.get("handle").asString()).matches("^[a-z]+\\.[a-z]+\\.\\d{5}@flowpay$");
        assertThat(body.get("status").asString()).isEqualTo("OPEN");
        assertThat(body.get("limitTier").asString()).isEqualTo("REGULAR");
        assertThat(body.get("mainBalance").get("amount").asString()).isEqualTo("0.00");
        assertThat(body.get("mainBalance").get("currency").asString()).isEqualTo("INR");
        assertThat(body.get("disputedBalance").get("amount").asString()).isEqualTo("0.00");
        assertThat(body.get("disputedBalance").get("currency").asString()).isEqualTo("INR");
        JsonNode limits = body.get("limits");
        assertThat(limits.get("window").asString()).isEqualTo("PT24H");
        assertThat(limits.get("transferMaximum").get("amount").asString()).isEqualTo("50000.00");
        assertThat(amounts(limits.get("outflow"), "limit", "used", "remaining"))
                .containsExactly("100000.00", "0.00", "100000.00");
        assertThat(amounts(limits.get("inflow"), "limit", "used", "remaining"))
                .containsExactly("200000.00", "0.00", "200000.00");
        assertThat(limits.get("fundingMaximum").get("amount").asString()).isEqualTo("50000.00");
        assertThat(amounts(limits.get("funding"), "limit", "used", "remaining"))
                .containsExactly("100000.00", "0.00", "100000.00");
        assertThat(amounts(limits.get("balanceCap"), "limit", "held", "reserved", "remaining"))
                .containsExactly("200000.00", "0.00", "0.00", "200000.00");
        UUID walletId = UUID.fromString(body.get("id").asString());
        assertThat(
                        dsl.fetchCount(
                                LEDGER_ACCOUNT,
                                LEDGER_ACCOUNT
                                        .WALLET_ID
                                        .eq(walletId)
                                        .and(
                                                LEDGER_ACCOUNT.KIND.eq(
                                                        LedgerAccountKind.MAIN_BALANCE))))
                .isEqualTo(1);
        assertThat(
                        dsl.fetchCount(
                                LEDGER_ACCOUNT,
                                LEDGER_ACCOUNT
                                        .WALLET_ID
                                        .eq(walletId)
                                        .and(LEDGER_ACCOUNT.KIND.eq(LedgerAccountKind.DISPUTED))))
                .isEqualTo(1);

        assertThat(
                        dsl.fetchCount(
                                OUTBOX,
                                OUTBOX.AGGREGATE_ID
                                        .eq(walletId)
                                        .and(OUTBOX.TYPE.eq(WalletProvisioned.TYPE))))
                .isEqualTo(1);
    }

    /**
     * The same event twice, then a KycVerified with a new event id for the same Customer: one
     * Wallet, one WalletProvisioned. A kyc event the service does not handle is skipped.
     */
    @Test
    void exactlyOneWalletPerCustomerUnderRedelivery() {
        UUID customer = UUID.randomUUID();
        UUID application = UUID.randomUUID();
        UUID event = UUID.randomUUID();

        send(application, UUID.randomUUID(), "flowpay.kyc.KycApplicationSubmitted", customer);
        send(application, event, KycVerified.TYPE, customer);
        send(application, event, KycVerified.TYPE, customer);
        UUID later = UUID.randomUUID();
        send(application, later, KycVerified.TYPE, customer);
        // Same key, same partition: once the last is in the inbox, every earlier one was handled.
        await().atMost(WAIT).until(() -> handled(later));

        assertThat(walletCount(customer)).isEqualTo(1);
        UUID walletId =
                dsl.select(WALLET.ID)
                        .from(WALLET)
                        .where(WALLET.CUSTOMER_ID.eq(customer))
                        .fetchOne(WALLET.ID);
        assertThat(dsl.fetchCount(OUTBOX, OUTBOX.AGGREGATE_ID.eq(walletId))).isEqualTo(1);
    }

    @Test
    void theWalletIsTheCallersOwn() {
        UUID verified = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        send(UUID.randomUUID(), event, KycVerified.TYPE, verified);
        await().atMost(WAIT).until(() -> handled(event));

        // Another Customer, with no Wallet of their own, never gets this one.
        assertThat(me(UUID.randomUUID())).hasStatus(HttpStatus.CONFLICT);
        assertThat(mvc.get().uri("/v1/wallets/me").exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
    }

    /** The {@code amount} of each named money field of a Limit, in order. */
    private static List<String> amounts(JsonNode limit, String... fields) {
        return Arrays.stream(fields)
                .map(field -> limit.get(field).get("amount").asString())
                .toList();
    }

    private MvcTestResult me(UUID customer) {
        return mvc.get()
                .uri("/v1/wallets/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(customer))
                .exchange();
    }

    /**
     * The contract record refuses a missing field, so the event never reaches provisioning: the
     * dispatcher dead-letters it instead of provisioning from half an event.
     */
    @Test
    void aKycVerifiedMissingAFieldProvisionsNothing() {
        UUID application = UUID.randomUUID();
        UUID incomplete = UUID.randomUUID();
        send(
                application,
                UUID.randomUUID(),
                KycVerified.TYPE,
                """
                {"customerId": "%s"}
                """
                        .formatted(incomplete));
        UUID later = UUID.randomUUID();
        send(application, later, KycVerified.TYPE, UUID.randomUUID());
        await().atMost(WAIT).until(() -> handled(later));

        assertThat(walletCount(incomplete)).isZero();
    }

    /** Sends the record Debezium would: keyed by the KYC application, CloudEvents headers. */
    private static void send(UUID application, UUID eventId, String type, UUID customer) {
        String payload =
                type.equals(KycVerified.TYPE)
                        ? """
                          {"customerId": "%s", "verifiedAt": "%s"}
                          """
                                .formatted(customer, Instant.now())
                        : """
                          {"applicationId": "%s", "customerId": "%s"}
                          """
                                .formatted(application, customer);
        send(application, eventId, type, payload);
    }

    private static void send(UUID application, UUID eventId, String type, String payload) {
        ProducerRecord<String, String> record =
                new ProducerRecord<>(TOPIC, application.toString(), payload);
        record.headers()
                .add("ce_id", eventId.toString().getBytes(UTF_8))
                .add("ce_type", type.getBytes(UTF_8))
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

    private int walletCount(UUID customer) {
        return dsl.fetchCount(WALLET, WALLET.CUSTOMER_ID.eq(customer));
    }

    private boolean handled(UUID eventId) {
        return dsl.fetchExists(
                dsl.selectOne()
                        .from("inbox")
                        .where(
                                "consumer_group = ? AND event_id = ?",
                                KycEventListener.GROUP,
                                eventId));
    }
}
