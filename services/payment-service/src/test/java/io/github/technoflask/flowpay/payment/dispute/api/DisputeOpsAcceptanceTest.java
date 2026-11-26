package io.github.technoflask.flowpay.payment.dispute.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeNews;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeSaga;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.dispute.persistence.DisputeRepository;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/**
 * A money step wallet-service refused for good, held for an operator, over HTTP: {@code ops}
 * retries it once the data is fixed ({@code POST /v1/ops/disputes/{id}/money-step-retry}) or skips
 * it as settled by hand ({@code .../money-step-skip}). The real database and workflow;
 * wallet-service is a fake. Same configuration as {@link DisputeWebhookAcceptanceTest}, so they
 * share a context.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "flowpay.stripe.webhook-secret=" + DisputeWebhookAcceptanceTest.TOP_UP_SECRET,
            "flowpay.stripe.dispute-webhook-secret=" + DisputeWebhookAcceptanceTest.SECRET
        })
@ExtendWith(OutputCaptureExtension.class)
@Import(DisputeFakes.class)
class DisputeOpsAcceptanceTest {

    private static final TestTokens tokens = new TestTokens();
    private static final Duration WITHIN = Duration.ofSeconds(10);

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private TopUpRepository topUps;
    @Autowired private DisputeRepository disputes;
    @Autowired private DisputeSaga saga;
    @Autowired private DisputeFakes.FakeHolds holds;

    private RestClient http;
    private String disputeId;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        disputeId = "du_" + UUID.randomUUID().toString().replace("-", "");
    }

    /** Refused, fixed, retried: the hold runs again and is recorded; a repeat finds nothing. */
    @Test
    void opsRetriesARefusedHoldOnceTheDataIsFixed(CapturedOutput output) {
        heldDispute(output);
        holds.refused.remove(disputeId);

        assertThat(post(opsToken(), "money-step-retry").status()).isEqualTo(204);

        await(() -> disputes.find(disputeId).orElseThrow().hasHold());
        assertThat(holds.callsFor(disputeId))
                .containsExactly("hold " + disputeId, "hold " + disputeId);
        Response again = post(opsToken(), "money-step-retry");
        assertThat(again.status()).isEqualTo(409);
        assertThat(again.body()).contains(DisputeOpsController.NOT_WAITING);
    }

    /** Settled by hand: skipped, so nothing is recorded as held, and the run carries on. */
    @Test
    void opsSkipsAHoldSettledByHand(CapturedOutput output) {
        heldDispute(output);

        assertThat(post(opsToken(), "money-step-skip").status()).isEqualTo(204);

        assertThat(holds.callsFor(disputeId)).containsExactly("hold " + disputeId);
        assertThat(disputes.find(disputeId).orElseThrow().hasHold()).isFalse();
    }

    /** A role gate: a Customer can't decide it, whoever they are. */
    @Test
    void onlyOpsMayDecide(CapturedOutput output) {
        heldDispute(output);

        Response denied = post(tokens.token(UUID.randomUUID()), "money-step-retry");

        assertThat(denied.status()).isEqualTo(403);
        assertThat(denied.body()).contains("PAYMENT_OPS_ONLY");
    }

    /** admin sits beside ops, not above it: it reads dashboards and moves no money. */
    @Test
    void anAdminMayNotDecide(CapturedOutput output) {
        heldDispute(output);

        Response denied =
                post(
                        tokens.token(UUID.randomUUID(), TestTokens.roles("admin")),
                        "money-step-retry");

        assertThat(denied.status()).isEqualTo(403);
        assertThat(denied.body()).contains("PAYMENT_OPS_ONLY");
    }

    /** Nothing held: 409; no such dispute: 404. */
    @Test
    void aDisputeHoldingNothingIsAConflict() {
        tell(fundedTopUp());
        await(() -> holds.calls.contains("hold " + disputeId));
        await(() -> disputes.find(disputeId).orElseThrow().hasHold());

        assertThat(post(opsToken(), "money-step-skip").status()).isEqualTo(409);
        disputeId = "du_nobody";
        assertThat(post(opsToken(), "money-step-retry").status()).isEqualTo(404);
    }

    /** A dispute on a FUNDED Top-up whose hold wallet-service refuses: held for an operator. */
    private void heldDispute(CapturedOutput output) {
        holds.refused.add(disputeId);
        tell(fundedTopUp());
        await(() -> output.getAll().contains("Dispute " + disputeId + ": wallet-service refused"));
    }

    private void tell(TopUp topUp) {
        saga.tell(
                new DisputeNews(
                        disputeId,
                        topUp.paymentIntentId(),
                        topUp.id(),
                        Money.parse("500.00", Currency.INR),
                        "fraudulent",
                        null,
                        DisputeStatus.OPEN,
                        Instant.now().truncatedTo(ChronoUnit.SECONDS)));
    }

    private Response post(String token, String action) {
        return http.post()
                .uri("/v1/ops/disputes/" + disputeId + "/" + action)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange(
                        (request, response) -> {
                            try {
                                return new Response(
                                        response.getStatusCode().value(),
                                        new String(
                                                response.getBody().readAllBytes(),
                                                StandardCharsets.UTF_8));
                            } catch (IOException e) {
                                throw new IllegalStateException(e);
                            }
                        });
    }

    private String opsToken() {
        return tokens.token(UUID.randomUUID(), TestTokens.roles("ops"));
    }

    private TopUp fundedTopUp() {
        UUID id = UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        TopUp funded =
                new TopUp(
                        id,
                        UUID.randomUUID(),
                        "key-" + id,
                        Money.parse("500.00", Currency.INR),
                        TopUpState.FUNDED,
                        null,
                        "pi_" + id.toString().replace("-", ""),
                        null,
                        now,
                        now);
        topUps.insertIfKeyIsNew(funded);
        return funded;
    }

    /** Real time: the workflow's worker runs on its own threads. */
    private static void await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + WITHIN.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("waited %s", WITHIN).isLessThan(deadline);
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    private record Response(int status, String body) {}
}
