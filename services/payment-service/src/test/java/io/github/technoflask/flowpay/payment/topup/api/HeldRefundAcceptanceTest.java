package io.github.technoflask.flowpay.payment.topup.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.api.TopUpAcceptanceTest.FakeGateway;
import io.github.technoflask.flowpay.payment.topup.api.TopUpAcceptanceTest.FakeWallet;
import io.github.technoflask.flowpay.payment.topup.domain.ManualSettlement;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.RefundStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentSucceeded;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.temporal.client.WorkflowClient;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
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
 * A refund held for an operator (S-21.14), over HTTP, with the real database and the real workflow
 * on Temporal's test server: the Customer sees "contact support", and {@code ops} retries the
 * refund ({@code POST /v1/ops/top-ups/{id}/refund-retry}) or settles it by hand ({@code
 * .../manual-settlement}), which the workflow applies to the row.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TopUpAcceptanceTest.Fakes.class)
class HeldRefundAcceptanceTest {

    private static final TestTokens tokens = new TestTokens();
    private static final Duration WITHIN = Duration.ofSeconds(10);
    private static final String DECLINE = "WALLET_NOT_OPEN";

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired private TopUpRepository topUps;
    @Autowired private WorkflowClient temporal;
    @Autowired private FakeWallet wallet;
    @Autowired private FakeGateway gateway;

    private RestClient http;
    private UUID asha;
    private UUID operator;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        asha = UUID.randomUUID();
        operator = UUID.randomUUID();
    }

    /** Held, the Customer is told to contact support; fixed and retried, it is REFUNDING again. */
    @Test
    void opsRetriesAHeldRefundOnceItIsFixed() throws InterruptedException {
        UUID id = heldTopUp();
        JsonNode seen = json(get(tokens.token(asha), id));
        assertThat(seen.get("state").asString()).isEqualTo("REFUND_NEEDS_ATTENTION");
        assertThat(seen.get("failureCode").asString()).isEqualTo("PAYMENT_REFUND_FAILED");
        assertThat(seen.get("walletDeclineReason").asString()).isEqualTo(DECLINE);
        gateway.brokenRefunds.remove(id);

        Response retried = retry(opsToken(), id);

        assertThat(retried.status()).isEqualTo(200);
        assertThat(json(retried).get("state").asString()).isEqualTo("REFUNDING");
        // Nothing is held any more, so a repeat has nothing to retry.
        Response again = retry(opsToken(), id);
        assertThat(again.status()).isEqualTo(409);
        assertThat(json(again).get("code").asString())
                .isEqualTo(TopUpOpsController.NOT_NEEDING_ATTENTION);
    }

    /** Paid by hand while held: the workflow moves the row, and the Customer sees it. */
    @Test
    void opsSettlesAHeldRefundByHand() throws InterruptedException {
        UUID id = heldTopUp();

        Response settled = settle(opsToken(), id);

        assertThat(settled.status()).isEqualTo(200);
        assertThat(json(settled).get("state").asString()).isEqualTo("REFUNDED_MANUALLY");
        JsonNode seen = json(get(tokens.token(asha), id));
        assertThat(seen.get("state").asString()).isEqualTo("REFUNDED_MANUALLY");
        assertThat(seen.get("failureCode").isNull()).isTrue();
        temporal.newUntypedWorkflowStub(id.toString()).getResult(Void.class);
        assertThat(settle(opsToken(), id).status()).isEqualTo(200);
        assertThat(topUps.findSettlement(id))
                .contains(new ManualSettlement(operator, "UTR-2026-001"));
    }

    /** The refund broke after Stripe had made it: paying by hand is refused, a retry adopts it. */
    @Test
    void aHeldRefundStripeAlreadyMadeIsNotSettledByHand() throws InterruptedException {
        UUID id = heldTopUp();
        gateway.refundsAtStripe.put(
                FakeGateway.paymentIntentId(id.toString()),
                List.of(
                        new Refund(
                                FakeGateway.refundId(id.toString()),
                                RefundStatus.SUCCEEDED,
                                null)));

        Response refused = settle(opsToken(), id);

        assertThat(refused.status()).isEqualTo(409);
        assertThat(json(refused).get("code").asString())
                .isEqualTo(TopUpOpsController.REFUNDED_AT_PROVIDER);
        assertThat(json(refused).get("detail").asString()).contains("use refund-retry");
        assertThat(topUps.find(id).orElseThrow().state())
                .isEqualTo(TopUpState.REFUND_NEEDS_ATTENTION);
    }

    /** A role gate: the Top-up's own Customer can't retry their refund. */
    @Test
    void onlyOpsMayRetry() throws InterruptedException {
        UUID id = heldTopUp();

        Response denied = retry(tokens.token(asha), id);

        assertThat(denied.status()).isEqualTo(403);
        assertThat(json(denied).get("code").asString()).isEqualTo("PAYMENT_OPS_ONLY");
        assertThat(topUps.find(id).orElseThrow().state())
                .isEqualTo(TopUpState.REFUND_NEEDS_ATTENTION);
    }

    /** A refund nobody holds can't be retried; the workflow isn't asked for a closed one. */
    @Test
    void aRefundThatIsNotHeldIsAConflict() {
        UUID id = closedTopUpIn(TopUpState.REFUNDED);

        Response conflict = retry(opsToken(), id);

        assertThat(conflict.status()).isEqualTo(409);
        assertThat(json(conflict).get("code").asString())
                .isEqualTo(TopUpOpsController.NOT_NEEDING_ATTENTION);
        assertThat(retry(opsToken(), UUID.randomUUID()).status()).isEqualTo(404);
    }

    /** Started over HTTP, paid, declined by the Wallet, and its refund breaks. */
    private UUID heldTopUp() throws InterruptedException {
        String body =
                http.post()
                        .uri("/v1/top-ups")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(asha))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"amount\": \"500.00\", \"currency\": \"INR\"}")
                        .retrieve()
                        .body(String.class);
        UUID id = UUID.fromString(json.readTree(body).get("id").asString());
        wallet.declineFunding(id, DECLINE);
        gateway.brokenRefunds.add(id);
        temporal.newWorkflowStub(TopUpWorkflow.class, id.toString())
                .paymentSucceeded(new PaymentSucceeded(FakeGateway.paymentIntentId(id.toString())));
        awaitState(id, TopUpState.REFUND_NEEDS_ATTENTION);
        return id;
    }

    /** A Top-up whose workflow is long gone, written straight to the table. */
    private UUID closedTopUpIn(TopUpState state) {
        UUID id = UUID.randomUUID();
        Instant then = Instant.parse("2026-11-01T10:00:00Z");
        topUps.insertIfKeyIsNew(
                new TopUp(
                        id,
                        asha,
                        "key-" + id,
                        Money.parse("500.00", Currency.INR),
                        state,
                        DECLINE,
                        FakeGateway.paymentIntentId(id.toString()),
                        FakeGateway.refundId(id.toString()),
                        then,
                        then));
        return id;
    }

    private void awaitState(UUID id, TopUpState expected) throws InterruptedException {
        long deadline = System.nanoTime() + WITHIN.toNanos();
        while (topUps.find(id).orElseThrow().state() != expected && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(topUps.find(id).orElseThrow().state()).isEqualTo(expected);
    }

    private String opsToken() {
        return tokens.token(operator, TestTokens.roles("ops"));
    }

    private Response retry(String token, UUID id) {
        return post(token, "/v1/ops/top-ups/" + id + "/refund-retry", "");
    }

    private Response settle(String token, UUID id) {
        return post(
                token,
                "/v1/ops/top-ups/" + id + "/manual-settlement",
                "{\"reference\": \"UTR-2026-001\"}");
    }

    private Response post(String token, String path, String body) {
        return http.post()
                .uri(path)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange(HeldRefundAcceptanceTest::read);
    }

    private Response get(String token, UUID id) {
        return http.get()
                .uri("/v1/top-ups/" + id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange(HeldRefundAcceptanceTest::read);
    }

    private JsonNode json(Response response) {
        return json.readTree(response.body());
    }

    record Response(int status, @Nullable String body) {}

    private static Response read(HttpRequest request, ConvertibleClientHttpResponse response)
            throws IOException {
        return new Response(
                response.getStatusCode().value(),
                new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8));
    }
}
