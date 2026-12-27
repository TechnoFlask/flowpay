package io.github.technoflask.flowpay.payment.topup.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayRejectedException;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayUnavailableException;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentSucceeded;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.temporal.client.WorkflowClient;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.ActivityImpl;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code POST /v1/top-ups} and {@code GET /v1/top-ups/{id}} over HTTP, with the real database, the
 * real workflow on Temporal's in-process test server, and fakes for wallet-service's worker and
 * Stripe (S-19). Covers #51's acceptance criteria.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // aSlowStartAnswers202 waits this long; every other start must finish within it.
        properties = "flowpay.top-ups.start-wait=5s")
class TopUpAcceptanceTest {

    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired private WorkflowClient temporal;
    @Autowired private FakeWallet wallet;
    @Autowired private FakeGateway gateway;

    private RestClient http;
    private UUID asha;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        asha = UUID.randomUUID();
    }

    @Test
    void startsATopUpAndHandsTheOwnerItsClientSecret() {
        Response response = post(asha, newKey(), "500");

        assertThat(response.status()).isEqualTo(201);
        JsonNode body = json(response);
        String id = body.get("id").asString();
        assertThat(response.headers().getLocation()).hasToString("/v1/top-ups/" + id);
        assertThat(body.get("state").asString()).isEqualTo("AWAITING_PAYMENT");
        assertThat(body.get("amount").get("amount").asString()).isEqualTo("500.00");
        assertThat(body.get("amount").get("currency").asString()).isEqualTo("INR");
        assertThat(body.get("clientSecret").asString()).isEqualTo(FakeGateway.secretOf(id));

        JsonNode read = json(get(asha, id));
        assertThat(read.get("state").asString()).isEqualTo("AWAITING_PAYMENT");
        assertThat(read.get("clientSecret").asString()).isEqualTo(FakeGateway.secretOf(id));
    }

    /** AC: the same key again → the same Top-up and secret, and no second PaymentIntent. */
    @Test
    void aRepeatedRequestGetsTheSameTopUpAndNoSecondPayment() {
        String key = newKey();

        JsonNode first = json(post(asha, key, "500"));
        Response again = post(asha, key, "500.00");

        assertThat(again.status()).isEqualTo(201);
        assertThat(json(again).get("id")).isEqualTo(first.get("id"));
        assertThat(json(again).get("clientSecret")).isEqualTo(first.get("clientSecret"));
        assertThat(gateway.createdFor(UUID.fromString(first.get("id").asString()))).isEqualTo(1);
    }

    @Test
    void theSameKeyForAnotherAmountIsRefused() {
        String key = newKey();
        post(asha, key, "500");

        Response reused = post(asha, key, "600");

        assertThat(reused.status()).isEqualTo(422);
        assertThat(json(reused).get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
    }

    /** Keys are per Customer: another Customer's identical key is a new Top-up. */
    @Test
    void anotherCustomersSameKeyIsANewTopUp() {
        String key = newKey();

        JsonNode ashas = json(post(asha, key, "500"));
        JsonNode ravis = json(post(UUID.randomUUID(), key, "500"));

        assertThat(ravis.get("id")).isNotEqualTo(ashas.get("id"));
    }

    /** AC: a refusal ends the Top-up before any PaymentIntent; a repeat answers the same. */
    @Test
    void aRefusedTopUpChargesNothingAndAnswersTheSameEveryTime() {
        wallet.refuse(asha, "WALLET_NOT_OPEN");
        String key = newKey();

        Response refused = post(asha, key, "500");

        assertThat(refused.status()).isEqualTo(422);
        JsonNode problem = json(refused);
        assertThat(problem.get("code").asString()).isEqualTo("WALLET_NOT_OPEN");
        UUID id = UUID.fromString(problem.get("topUpId").asString());
        assertThat(gateway.createdFor(id)).isZero();
        assertThat(json(get(asha, id.toString())).get("state").asString()).isEqualTo("REFUSED");
        assertThat(json(get(asha, id.toString())).get("walletDeclineReason").asString())
                .isEqualTo("WALLET_NOT_OPEN");

        Response repeat = post(asha, key, "500");
        assertThat(repeat.status()).isEqualTo(422);
        assertThat(json(repeat).get("code")).isEqualTo(problem.get("code"));
        assertThat(json(repeat).get("topUpId")).isEqualTo(problem.get("topUpId"));
        assertThat(wallet.openFundingsFor(id)).isEqualTo(1);
    }

    /** AC: only the owner reads a Top-up or its secret; anyone else gets a plain 404. */
    @Test
    void anotherCustomerCannotSeeItLikeOneThatDoesNotExist() {
        String id = json(post(asha, newKey(), "500")).get("id").asString();
        UUID ravi = UUID.randomUUID();

        Response notTheirs = get(ravi, id);
        Response missing = get(ravi, UUID.randomUUID().toString());

        assertThat(notTheirs.status()).isEqualTo(404);
        assertThat(missing.status()).isEqualTo(404);
        assertThat(json(notTheirs).get("code")).isEqualTo(json(missing).get("code"));
        assertThat(notTheirs.body()).doesNotContain("secret");
    }

    @Test
    void aPaidTopUpEndsFundedWithoutItsSecret() throws Exception {
        String id = json(post(asha, newKey(), "500")).get("id").asString();

        temporal.newWorkflowStub(TopUpWorkflow.class, id)
                .paymentSucceeded(new PaymentSucceeded(FakeGateway.paymentIntentId(id)));
        temporal.newUntypedWorkflowStub(id).getResult(10, TimeUnit.SECONDS, Void.class);

        JsonNode funded = json(get(asha, id));
        assertThat(funded.get("state").asString()).isEqualTo("FUNDED");
        assertThat(funded.get("clientSecret").isNull()).isTrue();
        assertThat(wallet.fundWallets).contains(new FundWalletRequest(UUID.fromString(id)));
    }

    /** Slower than the wait: 202, then the client polls GET until the secret is there. */
    @Test
    void aSlowStartAnswers202AndTheSecretArrivesOnGet() throws Exception {
        CountDownLatch gate = wallet.hold(asha);

        Response accepted = post(asha, newKey(), "500");

        assertThat(accepted.status()).isEqualTo(202);
        String id = json(accepted).get("id").asString();
        assertThat(json(accepted).get("state").asString()).isEqualTo("CREATED");
        assertThat(accepted.headers().getLocation()).hasToString("/v1/top-ups/" + id);

        gate.countDown();
        JsonNode ready = poll(asha, id, "AWAITING_PAYMENT", Duration.ofSeconds(10));
        assertThat(ready.get("clientSecret").asString()).isEqualTo(FakeGateway.secretOf(id));
    }

    @Test
    void lessThanTheMinimumIsRefusedBeforeAnythingIsRecorded() {
        Response response = post(asha, newKey(), "99.99");

        assertThat(response.status()).isEqualTo(422);
        assertThat(json(response).get("code").asString()).isEqualTo("PAYMENT_TOP_UP_BELOW_MINIMUM");
        assertThat(json(response).get("minimum").get("amount").asString()).isEqualTo("100.00");
    }

    @Test
    void aTopUpNeedsAnIdempotencyKey() {
        Response response = post(asha, null, "500");

        assertThat(response.status()).isEqualTo(400);
        assertThat(json(response).get("code").asString()).isEqualTo("IDEMPOTENCY_KEY_MISSING");
    }

    @Test
    void anAmountIsAStringNotANumber() {
        Response response = post(asha, newKey(), "{\"amount\": 500, \"currency\": \"INR\"}", true);

        assertThat(response.status()).isEqualTo(400);
    }

    /** The client names the currency, as for a Transfer; Open Funding checks it (row 0.29). */
    @Test
    void theCurrencyIsRequiredAndMustBeOneFlowPayHolds() {
        Response missing = post(asha, newKey(), "{\"amount\": \"500\"}", true);
        Response unknown =
                post(asha, newKey(), "{\"amount\": \"500\", \"currency\": \"USD\"}", true);

        assertThat(missing.status()).isEqualTo(422);
        assertThat(unknown.status()).isEqualTo(422);
        assertThat(json(missing).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(json(unknown).get("code").asString()).isEqualTo("VALIDATION_FAILED");
    }

    /** No Wallet yet: recorded as Refused, but answered 409 like everywhere else (row 0.30). */
    @Test
    void noWalletYetIsAConflictLikeEverywhereElse() {
        wallet.refuse(asha, "WALLET_NOT_PROVISIONED");
        String key = newKey();

        Response refused = post(asha, key, "500");

        assertThat(refused.status()).isEqualTo(409);
        JsonNode problem = json(refused);
        assertThat(problem.get("code").asString()).isEqualTo("WALLET_NOT_PROVISIONED");
        String id = problem.get("topUpId").asString();
        assertThat(json(get(asha, id)).get("state").asString()).isEqualTo("REFUSED");
        assertThat(post(asha, key, "500").status()).isEqualTo(409);
    }

    /** The detail is the same for every refusal: the app words each code (row 0.29). */
    @Test
    void aRefusalCarriesTheCodeNotWording() {
        UUID ravi = UUID.randomUUID();
        wallet.refuse(asha, "WALLET_NOT_OPEN");
        wallet.refuse(ravi, "WALLET_BALANCE_CAP_EXCEEDED");

        JsonNode ashas = json(post(asha, newKey(), "500"));
        JsonNode ravis = json(post(ravi, newKey(), "500"));

        assertThat(ashas.get("detail")).isEqualTo(ravis.get("detail"));
        assertThat(ashas.get("code")).isNotEqualTo(ravis.get("code"));
    }

    /**
     * AC: Stripe refuses our request → 500 {@code PAYMENT_TOP_UP_FAILED}, the same on a repeat; the
     * Funding is released; GET shows FAILED with the code (S-20.5, S-20.6).
     */
    @Test
    void aPaymentWeCantCreateFailsTheTopUpAndReleasesItsFunding() {
        String key = newKey();

        Response failed = post(asha, key, FakeGateway.REFUSED_AMOUNT);

        assertThat(failed.status()).isEqualTo(500);
        JsonNode problem = json(failed);
        assertThat(problem.get("code").asString()).isEqualTo("PAYMENT_TOP_UP_FAILED");
        assertThat(problem.get("detail").asString()).contains("no card was charged");
        String id = problem.get("topUpId").asString();
        assertThat(failed.headers().getLocation()).hasToString("/v1/top-ups/" + id);
        // The answer doesn't wait for the release, so wait for the workflow to finish it.
        temporal.newUntypedWorkflowStub(id).getResult(Void.class);
        // contains, not exactly: the test server is shared, and another test skipping time
        // cancels the unpaid Top-ups earlier tests left behind.
        assertThat(wallet.cancelFundings).contains(new CancelFundingRequest(UUID.fromString(id)));

        JsonNode read = json(get(asha, id));
        assertThat(read.get("state").asString()).isEqualTo("FAILED");
        assertThat(read.get("failureCode").asString()).isEqualTo("PAYMENT_TOP_UP_FAILED");

        Response again = post(asha, key, FakeGateway.REFUSED_AMOUNT);
        assertThat(again.status()).isEqualTo(500);
        assertThat(json(again).get("topUpId").asString()).isEqualTo(id);
    }

    /** AC: nobody pays → after the window the Top-up is CANCELLED and its Funding released. */
    @Test
    void anUnpaidTopUpEndsCancelledWithItsFundingReleased() {
        String id = json(post(asha, newKey(), "500")).get("id").asString();

        // Waiting on the result lets the test server skip the 5 minutes.
        temporal.newUntypedWorkflowStub(id).getResult(Void.class);

        assertThat(json(get(asha, id)).get("state").asString()).isEqualTo("CANCELLED");
        assertThat(json(get(asha, id)).get("clientSecret").isNull()).isTrue();
        assertThat(wallet.cancelFundings).contains(new CancelFundingRequest(UUID.fromString(id)));
    }

    private JsonNode poll(UUID caller, String id, String state, Duration within)
            throws InterruptedException {
        long deadline = System.nanoTime() + within.toNanos();
        while (true) {
            JsonNode body = json(get(caller, id));
            if (body.get("state").asString().equals(state) || System.nanoTime() > deadline) {
                assertThat(body.get("state").asString()).isEqualTo(state);
                return body;
            }
            Thread.sleep(100);
        }
    }

    private Response post(UUID caller, String key, String amount) {
        return post(caller, key, "{\"amount\": \"" + amount + "\", \"currency\": \"INR\"}", true);
    }

    private Response post(UUID caller, String key, String body, boolean raw) {
        var request =
                http.post()
                        .uri("/v1/top-ups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(caller))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(body);
        if (key != null) {
            request = request.header("Idempotency-Key", key);
        }
        return request.exchange(TopUpAcceptanceTest::read);
    }

    private Response get(UUID caller, String id) {
        return http.get()
                .uri("/v1/top-ups/" + id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(caller))
                .exchange(TopUpAcceptanceTest::read);
    }

    private JsonNode json(Response response) {
        return json.readTree(response.body());
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    record Response(int status, HttpHeaders headers, String body) {}

    private static Response read(HttpRequest request, ConvertibleClientHttpResponse response)
            throws IOException {
        return new Response(
                response.getStatusCode().value(),
                response.getHeaders(),
                new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8));
    }

    @TestConfiguration
    static class Fakes {

        @Bean
        FakeWallet fakeWallet() {
            return new FakeWallet();
        }

        @Bean
        @Primary
        FakeGateway fakeGateway() {
            return new FakeGateway();
        }
    }

    /** wallet-service's worker: opens every Funding, except for Customers told to refuse. */
    @ActivityImpl(taskQueues = WalletActivities.TASK_QUEUE)
    static class FakeWallet implements WalletActivities {

        private final ConcurrentHashMap<UUID, String> refusals = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<UUID, CountDownLatch> holds = new ConcurrentHashMap<>();
        private final List<OpenFundingRequest> openFundings = new CopyOnWriteArrayList<>();
        final List<FundWalletRequest> fundWallets = new CopyOnWriteArrayList<>();
        final List<CancelFundingRequest> cancelFundings = new CopyOnWriteArrayList<>();

        private final ConcurrentHashMap<UUID, String> fundingDeclines = new ConcurrentHashMap<>();

        void refuse(UUID customerId, String code) {
            refusals.put(customerId, code);
        }

        /** FundWallet declines this Top-up after its card was charged: the refund path. */
        void declineFunding(UUID topUpId, String code) {
            fundingDeclines.put(topUpId, code);
        }

        /** Open Funding for this Customer waits until the returned latch is released. */
        CountDownLatch hold(UUID customerId) {
            CountDownLatch gate = new CountDownLatch(1);
            holds.put(customerId, gate);
            return gate;
        }

        long openFundingsFor(UUID topUpId) {
            return Set.copyOf(openFundings).stream()
                    .filter(request -> request.topUpId().equals(topUpId))
                    .count();
        }

        @Override
        public OpenFundingResult openFunding(OpenFundingRequest request) {
            CountDownLatch gate = holds.get(request.customerId());
            if (gate != null) {
                try {
                    gate.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            openFundings.add(request);
            String refusal = refusals.get(request.customerId());
            return refusal == null
                    ? OpenFundingResult.opened()
                    : OpenFundingResult.declined(refusal);
        }

        @Override
        public FundWalletResult fundWallet(FundWalletRequest request) {
            fundWallets.add(request);
            String decline = fundingDeclines.get(request.topUpId());
            return decline == null
                    ? FundWalletResult.completed()
                    : FundWalletResult.declined(decline);
        }

        @Override
        public CancelFundingResult cancelFunding(CancelFundingRequest request) {
            cancelFundings.add(request);
            return new CancelFundingResult(CancelFundingResult.Outcome.CANCELLED);
        }
    }

    /**
     * Stripe: one PaymentIntent per top-up id, counted. Refuses to create one for {@value
     * #REFUSED_AMOUNT}, as Stripe refuses a request it can't accept; cancels whatever it is asked
     * to.
     */
    static class FakeGateway implements PaymentGateway {

        static final String REFUSED_AMOUNT = "666.00";

        private final List<UUID> created = new CopyOnWriteArrayList<>();

        static String paymentIntentId(String topUpId) {
            return "pi_" + topUpId.replace("-", "");
        }

        static String secretOf(String topUpId) {
            return paymentIntentId(topUpId) + "_secret_test";
        }

        long createdFor(UUID topUpId) {
            return created.stream().filter(topUpId::equals).count();
        }

        @Override
        public PaymentIntent createPaymentIntent(UUID topUpId, Money amount) {
            if (amount.toPlainString().equals(REFUSED_AMOUNT)) {
                throw new PaymentGatewayRejectedException("Invalid API Key provided", null);
            }
            created.add(topUpId);
            return new PaymentIntent(
                    paymentIntentId(topUpId.toString()), secretOf(topUpId.toString()));
        }

        @Override
        public PaymentStatus cancelPaymentIntent(String paymentIntentId) {
            return PaymentStatus.CANCELED;
        }

        @Override
        public PaymentStatus paymentStatus(String paymentIntentId) {
            return PaymentStatus.AWAITING_CUSTOMER;
        }

        static String refundId(String topUpId) {
            return "re_" + topUpId.replace("-", "");
        }

        /** Refunds for these Top-ups break in a way no code plans for, until removed (S-21.14). */
        final Set<UUID> brokenRefunds = ConcurrentHashMap.newKeySet();

        /** Pending until the test delivers Stripe's webhook for it. */
        @Override
        public Refund refund(UUID topUpId, String paymentIntentId) {
            if (brokenRefunds.contains(topUpId)) {
                throw ApplicationFailure.newNonRetryableFailure(
                        "Stripe answered nonsense", "SomethingNobodyExpected");
            }
            return new Refund(refundId(topUpId.toString()), RefundStatus.PENDING, null);
        }

        @Override
        public Refund refundStatus(String refundId) {
            return new Refund(refundId, RefundStatus.PENDING, null);
        }

        /** What Stripe lists for a payment, by PaymentIntent; nothing unless a test says so. */
        final Map<String, List<Refund>> refundsAtStripe = new ConcurrentHashMap<>();

        /** Payments Stripe can't be asked about now. */
        final Set<String> unreachable = ConcurrentHashMap.newKeySet();

        @Override
        public List<Refund> refunds(String paymentIntentId) {
            if (unreachable.contains(paymentIntentId)) {
                throw new PaymentGatewayUnavailableException(new IOException("Stripe timed out"));
            }
            return refundsAtStripe.getOrDefault(paymentIntentId, List.of());
        }
    }
}
