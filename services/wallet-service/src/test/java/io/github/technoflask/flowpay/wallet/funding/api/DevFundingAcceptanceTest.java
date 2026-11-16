package io.github.technoflask.flowpay.wallet.funding.api;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;
import static io.github.technoflask.flowpay.wallet.jooq.tables.IdempotencyKey.IDEMPOTENCY_KEY;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.wallet.TestHttp;
import io.github.technoflask.flowpay.wallet.TestHttp.Response;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * #35's dev Funding over HTTP, under the {@code dev} profile: a Customer funds their own Wallet,
 * {@code GET /v1/wallets/me} shows the Main Balance, and a retry with the same key funds once.
 * {@code WalletAcceptanceTest} checks the endpoint does not exist without the profile.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // Short, so the lock-timeout test is quick; the others never wait on a lock.
        properties = "flowpay.idempotency.lock-timeout=500ms")
@ActiveProfiles("dev")
class DevFundingAcceptanceTest {

    private static final String FUNDINGS = "/v1/dev/wallets/me/fundings";
    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private ProvisionWallet provision;
    @Autowired private Ledger ledger;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;
    @Autowired private ObjectMapper json;

    private RestClient http;
    private Wallet wallet;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        wallet = TestWallets.provision(provision, tx);
    }

    @Test
    void fundsTheCallersWalletAndShowsTheMainBalance() {
        assertThat(mainBalance(wallet.customerId())).isEqualTo("0.00");

        Response funded =
                fund(wallet.customerId(), key(), "{\"amount\":\"500\",\"currency\":\"INR\"}");

        assertThat(funded.status()).isEqualTo(201);
        assertThat(funded.headers().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        assertThat(funded.headers().getLocation()).isNull();
        JsonNode body = json.readTree(funded.body());
        assertThat(body.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(body.get("amount").get("amount").asString()).isEqualTo("500.00");
        assertThat(body.get("amount").get("currency").asString()).isEqualTo("INR");
        assertThat(body.get("id").asString()).isNotBlank();
        assertThat(body.get("createdAt").asString()).isNotBlank();

        fund(wallet.customerId(), key(), "{\"amount\":\"0.50\",\"currency\":\"INR\"}");
        assertThat(mainBalance(wallet.customerId())).isEqualTo("500.50");
    }

    @Test
    void aRetryWithTheSameKeyFundsOnce() {
        String key = key();
        String body = "{\"amount\":\"250.00\",\"currency\":\"INR\"}";

        Response first = fund(wallet.customerId(), key, body);
        Response retry =
                fund(wallet.customerId(), key, "{ \"currency\": \"INR\", \"amount\": \"250.00\" }");

        assertThat(retry.status()).isEqualTo(201);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(json.readTree(retry.body())).isEqualTo(json.readTree(first.body()));
        assertThat(mainBalance(wallet.customerId())).isEqualTo("250.00");
        assertThat(dsl.fetchCount(FUNDING, FUNDING.WALLET_ID.eq(wallet.id()))).isEqualTo(1);
    }

    /**
     * The decline is committed with its reason, and a retry replays it rather than a second row.
     */
    @Test
    void aWalletThatIsNotOpenIsDeclinedAndTheDeclineIsReplayed() {
        TestWallets.setStatus(wallet.id(), WalletStatus.FROZEN);
        String key = key();
        String body = "{\"amount\":\"100\",\"currency\":\"INR\"}";

        Response declined = fund(wallet.customerId(), key, body);
        Response retry = fund(wallet.customerId(), key, body);

        assertThat(declined.status()).isEqualTo(422);
        assertThat(declined.headers().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        JsonNode problem = json.readTree(declined.body());
        assertThat(problem.get("code").asString()).isEqualTo("WALLET_NOT_OPEN");
        assertThat(problem.get("type").asString()).isEqualTo("urn:flowpay:problem:WALLET_NOT_OPEN");
        UUID fundingId = UUID.fromString(problem.get("fundingId").asString());
        assertThat(dsl.fetchSingle(FUNDING, FUNDING.ID.eq(fundingId)).getStatus())
                .isEqualTo("DECLINED");

        assertThat(retry.status()).isEqualTo(422);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(retry.headers().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        JsonNode replayed = json.readTree(retry.body());
        assertThat(replayed.get("code").asString()).isEqualTo("WALLET_NOT_OPEN");
        assertThat(replayed.get("fundingId").asString()).isEqualTo(fundingId.toString());
        assertThat(dsl.fetchCount(FUNDING, FUNDING.WALLET_ID.eq(wallet.id()))).isEqualTo(1);
        assertThat(mainBalance(wallet.customerId())).isEqualTo("0.00");
    }

    /** Up to the Balance Cap is fine; past it the owner sees the precise reason and the cap. */
    @Test
    void fundingPastTheBalanceCapIsDeclinedWithTheCapsValue() {
        assertThat(fund(wallet.customerId(), key(), amount("200000")).status()).isEqualTo(201);

        Response declined = fund(wallet.customerId(), key(), amount("0.01"));

        assertThat(declined.status()).isEqualTo(422);
        JsonNode problem = json.readTree(declined.body());
        assertThat(problem.get("code").asString()).isEqualTo("WALLET_BALANCE_CAP_EXCEEDED");
        assertThat(problem.get("limitValue").get("amount").asString()).isEqualTo("200000.00");
        assertThat(problem.get("limitValue").get("currency").asString()).isEqualTo("INR");
        assertThat(mainBalance(wallet.customerId())).isEqualTo("200000.00");
    }

    /** Thrown, so nothing is stored: a retry once the Wallet exists runs afresh. */
    @Test
    void aCustomerWithoutAWalletGetsAConflictThatIsNotStored() {
        UUID stranger = UUID.randomUUID();

        Response response = fund(stranger, key(), "{\"amount\":\"100\",\"currency\":\"INR\"}");

        assertThat(response.status()).isEqualTo(409);
        assertThat(json.readTree(response.body()).get("code").asString())
                .isEqualTo("WALLET_NOT_PROVISIONED");
        assertThat(dsl.fetchCount(IDEMPOTENCY_KEY, IDEMPOTENCY_KEY.CUSTOMER_ID.eq(stranger)))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"amount\":\"0\",\"currency\":\"INR\"}",
                "{\"amount\":\"0.00\",\"currency\":\"INR\"}",
                "{\"amount\":\"-5\",\"currency\":\"INR\"}",
                "{\"amount\":\"1.001\",\"currency\":\"INR\"}",
                "{\"amount\":\"1e3\",\"currency\":\"INR\"}",
                "{\"amount\":\"0100\",\"currency\":\"INR\"}",
                "{\"amount\":\"1000000000000\",\"currency\":\"INR\"}",
                "{\"amount\":\"100\",\"currency\":\"USD\"}",
                "{\"amount\":\"100\"}",
                "{\"amount\":null,\"currency\":\"INR\"}",
                "{\"currency\":\"INR\"}"
            })
    void anInvalidRequestIsRefusedAndFundsNothing(String body) {
        Response response = fund(wallet.customerId(), key(), body);

        assertThat(response.status()).isEqualTo(422);
        assertThat(json.readTree(response.body()).get("code").asString())
                .isEqualTo("VALIDATION_FAILED");
        assertThat(dsl.fetchCount(FUNDING, FUNDING.WALLET_ID.eq(wallet.id()))).isZero();
    }

    /** ADR-0004: an amount is a string; a JSON number is unreadable, not coerced. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "{\"amount\":100,\"currency\":\"INR\"}",
                "{\"amount\":100.5,\"currency\":\"INR\"}"
            })
    void anAmountAsAJsonNumberIsRefused(String body) {
        Response response = fund(wallet.customerId(), key(), body);

        assertThat(response.status()).isEqualTo(400);
        assertThat(dsl.fetchCount(FUNDING, FUNDING.WALLET_ID.eq(wallet.id()))).isZero();
    }

    /**
     * ADR-0006: a Funding stuck behind another transaction's lock is a 503 with {@code
     * Retry-After}; it rolls back whole, key included, so the retry with the same key funds.
     */
    @Test
    void aLockTimeoutIsA503AndTheRetryFunds() throws Exception {
        UUID mainBalance = ledger.mainBalanceId(wallet.id());
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder =
                CompletableFuture.runAsync(
                        () ->
                                tx.executeWithoutResult(
                                        status -> {
                                            ledger.lock(List.of(mainBalance));
                                            locked.countDown();
                                            try {
                                                release.await(20, TimeUnit.SECONDS);
                                            } catch (InterruptedException e) {
                                                Thread.currentThread().interrupt();
                                            }
                                        }));
        String key = key();
        String body = "{\"amount\":\"75\",\"currency\":\"INR\"}";
        Response timedOut;
        try {
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            timedOut = fund(wallet.customerId(), key, body);
        } finally {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }

        assertThat(timedOut.status()).isEqualTo(503);
        assertThat(timedOut.headers().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("1");
        assertThat(json.readTree(timedOut.body()).get("code").asString())
                .isEqualTo("TEMPORARILY_UNAVAILABLE");
        assertThat(dsl.fetchCount(FUNDING, FUNDING.WALLET_ID.eq(wallet.id()))).isZero();
        assertThat(
                        dsl.fetchCount(
                                IDEMPOTENCY_KEY,
                                IDEMPOTENCY_KEY.CUSTOMER_ID.eq(wallet.customerId())))
                .isZero();

        Response retry = fund(wallet.customerId(), key, body);

        assertThat(retry.status()).isEqualTo(201);
        assertThat(retry.headers().getFirst("Idempotent-Replayed")).isNull();
        assertThat(mainBalance(wallet.customerId())).isEqualTo("75.00");
    }

    @Test
    void anIdempotencyKeyIsRequired() {
        Response response =
                fund(wallet.customerId(), null, "{\"amount\":\"100\",\"currency\":\"INR\"}");

        assertThat(response.status()).isEqualTo(400);
        assertThat(json.readTree(response.body()).get("code").asString())
                .isEqualTo("IDEMPOTENCY_KEY_MISSING");
        assertThat(dsl.fetchCount(FUNDING, FUNDING.WALLET_ID.eq(wallet.id()))).isZero();
    }

    private Response fund(UUID customer, String key, String body) {
        RestClient.RequestBodySpec request =
                http.post()
                        .uri(FUNDINGS)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(customer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body);
        if (key != null) {
            request.header("Idempotency-Key", key);
        }
        return request.exchange(TestHttp::read);
    }

    private String mainBalance(UUID customer) {
        String body =
                http.get()
                        .uri("/v1/wallets/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(customer))
                        .retrieve()
                        .body(String.class);
        JsonNode mainBalance = json.readTree(body).get("mainBalance");
        assertThat(mainBalance.get("currency").asString()).isEqualTo("INR");
        return mainBalance.get("amount").asString();
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    private static String amount(String amount) {
        return "{\"amount\":\"" + amount + "\",\"currency\":\"INR\"}";
    }
}
