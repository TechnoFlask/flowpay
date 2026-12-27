package io.github.technoflask.flowpay.payment.topup.api;

import static io.github.technoflask.flowpay.payment.StripeWebhookSigning.event;
import static io.github.technoflask.flowpay.payment.StripeWebhookSigning.newEventId;
import static io.github.technoflask.flowpay.payment.StripeWebhookSigning.sign;
import static io.github.technoflask.flowpay.payment.jooq.tables.PaymentEvent.PAYMENT_EVENT;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.api.TopUpAcceptanceTest.FakeGateway;
import io.github.technoflask.flowpay.payment.topup.api.TopUpAcceptanceTest.FakeWallet;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.temporal.client.WorkflowClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.jooq.DSLContext;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.ObjectMapper;

/**
 * {@code POST /webhooks/stripe} over HTTP (S-20.8), with no bearer token, events signed exactly as
 * Stripe signs them, the real database and the real workflow on Temporal's test server. Covers
 * #52's acceptance criteria for the webhook: a bad or old signature does nothing; the same event
 * twice funds once; a mismatch is not signalled and alerts. And #53's: a refund's outcome reaches
 * its workflow, and a late failure after the workflow closed is recorded.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "flowpay.top-ups.start-wait=2s",
            "flowpay.stripe.webhook-secret=" + StripeWebhookAcceptanceTest.SECRET
        })
@Import(TopUpAcceptanceTest.Fakes.class)
@ExtendWith(OutputCaptureExtension.class)
class StripeWebhookAcceptanceTest {

    static final String SECRET = "whsec_test_secret";

    private static final TestTokens tokens = new TestTokens();
    private static final Duration WITHIN = Duration.ofSeconds(10);

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private ObjectMapper json;
    @Autowired private TopUpRepository topUps;
    @Autowired private DSLContext db;
    @Autowired private FakeWallet wallet;
    @Autowired private WorkflowClient temporal;

    private RestClient http;
    private UUID asha;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        asha = UUID.randomUUID();
    }

    /** AC: the same event delivered twice funds once. */
    @Test
    void aSucceededEventFundsTheWalletOnceHoweverOftenItComes() throws InterruptedException {
        UUID id = startTopUp();
        String event = paymentEvent(newEventId(), "payment_intent.succeeded", id, 50000);

        assertThat(deliver(event)).isEqualTo(200);
        assertThat(deliver(event)).isEqualTo(200);

        awaitState(id, TopUpState.FUNDED);
        assertThat(wallet.fundWallets.stream().filter(new FundWalletRequest(id)::equals))
                .hasSize(1);
        assertThat(loggedOutcomes(id)).containsExactly("SIGNALLED");
    }

    @Test
    void aCanceledEventCancelsTheTopUpAndReleasesItsFunding() throws InterruptedException {
        UUID id = startTopUp();

        assertThat(deliver(paymentEvent(newEventId(), "payment_intent.canceled", id, 50000)))
                .isEqualTo(200);

        awaitState(id, TopUpState.CANCELLED);
        // The row is CANCELLED before the release, so wait for the workflow to finish both.
        awaitClosed(id);
        assertThat(wallet.cancelFundings).contains(new CancelFundingRequest(id));
    }

    /** AC: a bad signature is refused and nothing is signalled. */
    @Test
    void aBadSignatureIsRefusedAndChangesNothing() throws InterruptedException {
        UUID id = startTopUp();
        String event = paymentEvent(newEventId(), "payment_intent.succeeded", id, 50000);

        int status = deliver(event, sign(event, Instant.now(), "whsec_someone_else"));

        assertThat(status).isEqualTo(400);
        Thread.sleep(500);
        assertThat(state(id)).isEqualTo(TopUpState.AWAITING_PAYMENT);
        assertThat(loggedOutcomes(id)).isEmpty();
    }

    /** AC: an old signature is a replay, refused like a bad one. */
    @Test
    void anOldSignatureIsRefused() {
        UUID id = startTopUp();
        String event = paymentEvent(newEventId(), "payment_intent.succeeded", id, 50000);

        int status =
                deliver(event, sign(event, Instant.now().minus(Duration.ofMinutes(10)), SECRET));

        assertThat(status).isEqualTo(400);
        assertThat(state(id)).isEqualTo(TopUpState.AWAITING_PAYMENT);
    }

    @Test
    void noSignatureIsRefused() {
        int status =
                http.post()
                        .uri(StripeWebhookController.PATH)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{}")
                        .exchange((request, response) -> response.getStatusCode().value());

        assertThat(status).isEqualTo(400);
    }

    /** S-20.2: a mismatch is answered 200 (a retry can't fix it), not signalled, and alerts. */
    @Test
    void anEventForAnotherAmountIsNotSignalledButAlerts(CapturedOutput output)
            throws InterruptedException {
        UUID id = startTopUp();
        String eventId = newEventId();

        assertThat(deliver(paymentEvent(eventId, "payment_intent.succeeded", id, 60000)))
                .isEqualTo(200);

        Thread.sleep(500);
        assertThat(state(id)).isEqualTo(TopUpState.AWAITING_PAYMENT);
        assertThat(loggedOutcomes(id)).containsExactly("MISMATCH");
        assertThat(output.getAll())
                .contains(eventId)
                .contains("contradicts Top-up " + id)
                .contains("60000 inr");
    }

    @Test
    void anEventForATopUpWeDontHaveIsLogged() {
        UUID unknown = UUID.randomUUID();

        assertThat(deliver(paymentEvent(newEventId(), "payment_intent.succeeded", unknown, 50000)))
                .isEqualTo(200);

        assertThat(loggedOutcomes(unknown)).containsExactly("UNKNOWN_TOP_UP");
    }

    /** A refund with no outcome yet is logged and answered 200. */
    @Test
    void otherEventsAreLoggedAndIgnored() {
        String eventId = newEventId();
        String refund =
                event(
                        eventId,
                        "refund.created",
                        """
                        {"id": "re_3Test", "object": "refund", "amount": 50000, "currency": "inr",
                         "payment_intent": "pi_3Refunded", "status": "pending"}
                        """);

        assertThat(deliver(refund)).isEqualTo(200);

        assertThat(
                        db.select(PAYMENT_EVENT.OUTCOME, PAYMENT_EVENT.PAYMENT_INTENT_ID)
                                .from(PAYMENT_EVENT)
                                .where(PAYMENT_EVENT.ID.eq(eventId))
                                .fetchOne()
                                .intoArray())
                .containsExactly("IGNORED", "pi_3Refunded");
    }

    /** A payment event carrying something else: nothing to act on, so a human looks. */
    @Test
    void aPaymentEventWithoutAPaymentIsUnreadableAndAlerts(CapturedOutput output) {
        String eventId = newEventId();
        String odd =
                event(
                        eventId,
                        "payment_intent.succeeded",
                        """
                        {"id": "cus_3Test", "object": "customer"}
                        """);

        assertThat(deliver(odd)).isEqualTo(200);

        assertThat(
                        db.select(PAYMENT_EVENT.OUTCOME)
                                .from(PAYMENT_EVENT)
                                .where(PAYMENT_EVENT.ID.eq(eventId))
                                .fetchOne(PAYMENT_EVENT.OUTCOME))
                .isEqualTo("UNREADABLE");
        assertThat(output.getAll())
                .contains(eventId)
                .contains("doesn't carry the object its type should");
    }

    /**
     * Late news about a Top-up that has moved further since: a payment that was refunded agrees, a
     * cancellation of it doesn't.
     */
    @Test
    void lateNewsAgreesWithWhateverCanFollowIt() {
        UUID id = UUID.randomUUID();
        Instant then = Timestamps.now(Clock.systemUTC()).minus(Duration.ofDays(40));
        topUps.insertIfKeyIsNew(
                new TopUp(
                        id,
                        asha,
                        "key-" + id,
                        Money.parse("500.00", Currency.INR),
                        TopUpState.REFUND_FAILED,
                        "WALLET_NOT_OPEN",
                        FakeGateway.paymentIntentId(id.toString()),
                        FakeGateway.refundId(id.toString()),
                        then,
                        then));

        deliver(paymentEvent(newEventId(), "payment_intent.succeeded", id, 50000));
        assertThat(loggedOutcomes(id)).containsExactly("LATE");
        deliver(refundEvent(newEventId(), "refund.updated", id, "succeeded"));
        assertThat(loggedOutcomes(id)).containsExactly("LATE", "LATE");
        deliver(paymentEvent(newEventId(), "payment_intent.canceled", id, 50000));
        assertThat(loggedOutcomes(id)).containsExactlyInAnyOrder("LATE", "LATE", "CONTRADICTS");
    }

    /**
     * A dispute event belongs on the dispute endpoint: ticked here by mistake, it alerts, or the
     * dispute would never start its workflow.
     */
    @Test
    void aDisputeEventHereIsMisroutedAndAlerts(CapturedOutput output) {
        String eventId = newEventId();
        String dispute =
                event(
                        eventId,
                        "charge.dispute.created",
                        """
                        {"id": "du_3Misrouted", "object": "dispute", "amount": 50000,
                         "currency": "inr", "payment_intent": "pi_3Misrouted",
                         "status": "needs_response", "reason": "fraudulent", "created": 1763888400}
                        """);

        assertThat(deliver(dispute)).isEqualTo(200);

        assertThat(
                        db.select(PAYMENT_EVENT.OUTCOME, PAYMENT_EVENT.PAYMENT_INTENT_ID)
                                .from(PAYMENT_EVENT)
                                .where(PAYMENT_EVENT.ID.eq(eventId))
                                .fetchOne()
                                .intoArray())
                .containsExactly("MISROUTED", "pi_3Misrouted");
        assertThat(output.getAll()).contains(eventId).contains("belongs on the dispute endpoint");
    }

    /**
     * After the workflow closed: news that agrees with the row is late and fine; news that
     * contradicts it alerts. Both are 200.
     */
    @Test
    void lateEventsAreCheckedAgainstTheRow(CapturedOutput output) throws InterruptedException {
        UUID id = startTopUp();
        deliver(paymentEvent(newEventId(), "payment_intent.succeeded", id, 50000));
        awaitState(id, TopUpState.FUNDED);
        awaitClosed(id);

        assertThat(deliver(paymentEvent(newEventId(), "payment_intent.succeeded", id, 50000)))
                .isEqualTo(200);
        String canceled = newEventId();
        assertThat(deliver(paymentEvent(canceled, "payment_intent.canceled", id, 50000)))
                .isEqualTo(200);

        assertThat(loggedOutcomes(id))
                .containsExactlyInAnyOrder("SIGNALLED", "LATE", "CONTRADICTS");
        assertThat(output.getAll()).contains(canceled).contains("closed FUNDED");
    }

    /**
     * #53: the Wallet declines after the charge, so the workflow refunds; Stripe's refund webhook
     * finds the Top-up by its payment, with none of our metadata (S-21.12), and ends it REFUNDED.
     */
    @Test
    void aRefundsOutcomeFindsItsTopUpByThePayment() throws InterruptedException {
        UUID id = startTopUp();
        wallet.declineFunding(id, "WALLET_NOT_OPEN");
        deliver(paymentEvent(newEventId(), "payment_intent.succeeded", id, 50000));
        awaitState(id, TopUpState.REFUNDING);

        assertThat(deliver(refundEvent(newEventId(), "refund.updated", id, "succeeded")))
                .isEqualTo(200);

        awaitState(id, TopUpState.REFUNDED);
        TopUp refunded = topUps.find(id).orElseThrow();
        assertThat(refunded.walletDeclineReason()).isEqualTo("WALLET_NOT_OPEN");
        assertThat(refunded.refundId()).isEqualTo(FakeGateway.refundId(id.toString()));
        assertThat(loggedOutcomes(id)).containsExactly("SIGNALLED", "SIGNALLED");
    }

    /**
     * AC: a {@code refund.failed} days later, after the workflow closed REFUNDED, ends the Top-up
     * REFUND_FAILED and alerts (S-21.10). Delivered again, it agrees with the row.
     */
    @Test
    void aRefundFailureAfterTheWorkflowClosedIsRecordedAndAlerts(CapturedOutput output) {
        UUID id = UUID.randomUUID();
        Instant then = Timestamps.now(Clock.systemUTC()).minus(Duration.ofDays(40));
        topUps.insertIfKeyIsNew(
                new TopUp(
                        id,
                        asha,
                        "key-" + id,
                        Money.parse("500.00", Currency.INR),
                        TopUpState.REFUNDED,
                        "WALLET_NOT_OPEN",
                        FakeGateway.paymentIntentId(id.toString()),
                        FakeGateway.refundId(id.toString()),
                        then,
                        then));

        assertThat(deliver(refundEvent(newEventId(), "refund.failed", id, "failed")))
                .isEqualTo(200);
        assertThat(deliver(refundEvent(newEventId(), "refund.failed", id, "failed")))
                .isEqualTo(200);

        assertThat(state(id)).isEqualTo(TopUpState.REFUND_FAILED);
        assertThat(loggedOutcomes(id)).containsExactlyInAnyOrder("REFUND_FAILED_LATE", "LATE");
        assertThat(output.getAll())
                .contains("after the Top-up closed REFUNDED")
                .contains("expired_or_canceled_card");
    }

    private UUID startTopUp() {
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
        assertThat(state(id)).isEqualTo(TopUpState.AWAITING_PAYMENT);
        return id;
    }

    private int deliver(String payload) {
        return deliver(payload, sign(payload, Instant.now(), SECRET));
    }

    private int deliver(String payload, String signature) {
        return http.post()
                .uri(StripeWebhookController.PATH)
                .header("Stripe-Signature", signature)
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .exchange((request, response) -> response.getStatusCode().value());
    }

    private TopUpState state(UUID id) {
        return topUps.find(id).orElseThrow().state();
    }

    private void awaitState(UUID id, TopUpState expected) throws InterruptedException {
        long deadline = System.nanoTime() + WITHIN.toNanos();
        while (state(id) != expected && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
        assertThat(state(id)).isEqualTo(expected);
    }

    /** The last state is written before the workflow returns; wait until it has. */
    private void awaitClosed(UUID id) {
        temporal.newUntypedWorkflowStub(id.toString()).getResult(Void.class);
    }

    private java.util.List<String> loggedOutcomes(UUID topUpId) {
        return db.select(PAYMENT_EVENT.OUTCOME)
                .from(PAYMENT_EVENT)
                .where(PAYMENT_EVENT.TOP_UP_ID.eq(topUpId))
                .fetch(PAYMENT_EVENT.OUTCOME);
    }

    /** A PaymentIntent event for the PaymentIntent the fake gateway created for this Top-up. */
    private static String paymentEvent(String eventId, String type, UUID topUpId, long paise) {
        String status = type.endsWith("succeeded") ? "succeeded" : "canceled";
        return event(
                eventId,
                type,
                """
                {"id": "%s", "object": "payment_intent", "amount": %d, "currency": "inr",
                 "status": "%s", "metadata": {"top_up_id": "%s"}}
                """
                        .formatted(
                                FakeGateway.paymentIntentId(topUpId.toString()),
                                paise,
                                status,
                                topUpId));
    }

    /** A refund event for the refund the fake gateway made for this Top-up's payment. */
    private static String refundEvent(String eventId, String type, UUID topUpId, String status) {
        String reason = status.equals("failed") ? "\"expired_or_canceled_card\"" : "null";
        return event(
                eventId,
                type,
                """
                {"id": "%s", "object": "refund", "amount": 50000, "currency": "inr",
                 "payment_intent": "%s", "status": "%s", "failure_reason": %s}
                """
                        .formatted(
                                FakeGateway.refundId(topUpId.toString()),
                                FakeGateway.paymentIntentId(topUpId.toString()),
                                status,
                                reason));
    }
}
