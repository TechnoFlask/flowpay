package io.github.technoflask.flowpay.payment.dispute.api;

import static io.github.technoflask.flowpay.payment.StripeWebhookSigning.event;
import static io.github.technoflask.flowpay.payment.StripeWebhookSigning.newEventId;
import static io.github.technoflask.flowpay.payment.StripeWebhookSigning.sign;
import static io.github.technoflask.flowpay.payment.jooq.tables.PaymentEvent.PAYMENT_EVENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.dispute.persistence.DisputeRepository;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeWorkflow.News;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.api.history.v1.WorkflowExecutionSignaledEventAttributes;
import io.temporal.client.WorkflowClient;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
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
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.client.RestClient;

/**
 * {@code POST /webhooks/stripe/disputes} over HTTP: no bearer token, events signed with the dispute
 * endpoint's own secret, the real database and Temporal's test server. A dispute that checks out
 * starts or wakes its workflow by Signal-With-Start; every other case is logged, and those a human
 * must look at alert.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "flowpay.stripe.webhook-secret=" + DisputeWebhookAcceptanceTest.TOP_UP_SECRET,
            "flowpay.stripe.dispute-webhook-secret=" + DisputeWebhookAcceptanceTest.SECRET
        })
@ExtendWith(OutputCaptureExtension.class)
@Import(DisputeFakes.class)
class DisputeWebhookAcceptanceTest {

    static final String SECRET = "whsec_test_dispute_secret";
    static final String TOP_UP_SECRET = "whsec_test_top_up_secret";

    private static final TestTokens tokens = new TestTokens();
    private static final long OPENED = 1763888400L;
    private static final long DUE_BY = 1764493200L;

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private TopUpRepository topUps;
    @Autowired private DSLContext db;
    @Autowired private WorkflowClient temporal;
    @Autowired private DisputeRepository disputes;
    @Autowired private DisputeFakes.FakeHolds holds;

    private RestClient http;
    private TopUp topUp;

    @BeforeEach
    void setUp() {
        http = RestClient.create("http://localhost:" + port);
        topUp = fundedTopUp();
    }

    /**
     * A part of the Top-up disputed (S-22.3: the hold is capped later, not here). The workflow is
     * started with the dispute in our words: our status, the amount as a plain decimal.
     */
    @Test
    void aDisputeStartsItsWorkflowWithTheNews() {
        String disputeId = disputeId();
        String eventId = newEventId();

        assertThat(
                        deliver(
                                disputeEvent(
                                        eventId,
                                        "charge.dispute.created",
                                        disputeId,
                                        topUp.paymentIntentId(),
                                        30000,
                                        "inr",
                                        "needs_response")))
                .isEqualTo(200);

        assertThat(outcome(eventId)).isEqualTo("SIGNALLED");
        assertThat(news(disputeId))
                .containsExactly(
                        new News(
                                disputeId,
                                topUp.paymentIntentId(),
                                topUp.id(),
                                "300.00",
                                "INR",
                                "fraudulent",
                                Instant.ofEpochSecond(DUE_BY),
                                DisputeStatus.OPEN,
                                Instant.ofEpochSecond(OPENED)));
    }

    /**
     * End to end: {@code created} and {@code closed} share the dispute id, so the second wakes the
     * run the first started. The run holds the disputed amount, forfeits it on the loss, and writes
     * LOST last.
     */
    @Test
    void aLostDisputeIsHeldThenForfeited() {
        String disputeId = disputeId();
        String created = newEventId();
        String closed = newEventId();
        deliver(dispute(created, "charge.dispute.created", disputeId, "needs_response"));
        await(() -> holds.calls.contains("hold " + disputeId));

        assertThat(deliver(dispute(closed, "charge.dispute.closed", disputeId, "lost")))
                .isEqualTo(200);
        temporal.newUntypedWorkflowStub(disputeId).getResult(Void.class);

        assertThat(List.of(outcome(created), outcome(closed)))
                .containsExactly("SIGNALLED", "SIGNALLED");
        assertThat(holds.callsFor(disputeId))
                .containsExactly("hold " + disputeId, "forfeit " + disputeId);
        Dispute recorded = disputes.find(disputeId).orElseThrow();
        assertThat(recorded.status()).isEqualTo(DisputeStatus.LOST);
        assertThat(recorded.shortfall()).isEqualTo(Money.parse("0.00", Currency.INR));
        assertThat(recorded.closedAt()).isNotNull();
    }

    /** S-22.6 amended: not a dispute about a top-up of ours, so no workflow; a human handles it. */
    @Test
    void aDisputeOnAPaymentWeDontHaveAlerts(CapturedOutput output) {
        String disputeId = disputeId();
        String eventId = newEventId();

        deliver(
                disputeEvent(
                        eventId,
                        "charge.dispute.created",
                        disputeId,
                        "pi_3NotOurs",
                        50000,
                        "inr",
                        "needs_response"));

        assertThat(outcome(eventId)).isEqualTo("UNKNOWN_TOP_UP");
        assertThat(output.getAll()).contains(disputeId).contains("which no Top-up of ours has");
        assertNoWorkflow(disputeId);
    }

    /** A status Stripe adds later is alerted, never guessed. */
    @Test
    void aStatusWeDontMapAlerts(CapturedOutput output) {
        String disputeId = disputeId();
        String eventId = newEventId();

        deliver(
                disputeEvent(
                        eventId,
                        "charge.dispute.created",
                        disputeId,
                        topUp.paymentIntentId(),
                        50000,
                        "inr",
                        "brand_new_status"));

        assertThat(outcome(eventId)).isEqualTo("UNKNOWN_STATUS");
        assertThat(output.getAll()).contains("brand_new_status").contains("which we don't map");
        assertNoWorkflow(disputeId);
    }

    /**
     * Stripe disputes in the charge's currency, so another one means bad data: a human looks. USD
     * is one FlowPay doesn't hold, so the adapter can't read the amount at all.
     */
    @Test
    void aDisputeInAnotherCurrencyAlerts(CapturedOutput output) {
        String disputeId = disputeId();
        String eventId = newEventId();

        deliver(
                disputeEvent(
                        eventId,
                        "charge.dispute.created",
                        disputeId,
                        topUp.paymentIntentId(),
                        600,
                        "usd",
                        "needs_response"));

        assertThat(outcome(eventId)).isEqualTo("MISMATCH");
        assertThat(output.getAll()).contains(disputeId).contains("disputes 600 usd");
        assertNoWorkflow(disputeId);
    }

    /** The cross-alert: a top-up event ticked on this endpoint would otherwise go unhandled. */
    @Test
    void aPaymentEventHereIsMisroutedAndAlerts(CapturedOutput output) {
        String eventId = newEventId();
        String payment =
                event(
                        eventId,
                        "payment_intent.succeeded",
                        """
                        {"id": "%s", "object": "payment_intent", "amount": 50000,
                         "currency": "inr", "status": "succeeded", "metadata": {}}
                        """
                                .formatted(topUp.paymentIntentId()));

        assertThat(deliver(payment)).isEqualTo(200);

        assertThat(outcome(eventId)).isEqualTo("MISROUTED");
        assertThat(output.getAll()).contains(eventId).contains("belongs on the top-up endpoint");
    }

    /** A dispute event carrying something else: nothing to act on, so a human looks. */
    @Test
    void aDisputeEventWithoutADisputeIsUnreadableAndAlerts(CapturedOutput output) {
        String eventId = newEventId();
        String odd =
                event(
                        eventId,
                        "charge.dispute.created",
                        """
                        {"id": "cus_3Test", "object": "customer"}
                        """);

        assertThat(deliver(odd)).isEqualTo(200);

        assertThat(outcome(eventId)).isEqualTo("UNREADABLE");
        assertThat(output.getAll()).contains(eventId).contains("carries no dispute");
    }

    /**
     * Only {@code created} and {@code closed} are handled; the workflow's fetch catches the rest.
     */
    @Test
    void otherDisputeEventsAreIgnored() {
        String disputeId = disputeId();
        String eventId = newEventId();

        deliver(
                disputeEvent(
                        eventId,
                        "charge.dispute.updated",
                        disputeId,
                        topUp.paymentIntentId(),
                        50000,
                        "inr",
                        "under_review"));

        assertThat(outcome(eventId)).isEqualTo("IGNORED");
        assertNoWorkflow(disputeId);
    }

    /** Each endpoint has its own secret: the top-up endpoint's doesn't verify here. */
    @Test
    void theTopUpEndpointsSecretIsRefused() {
        String disputeId = disputeId();
        String event = dispute(newEventId(), "charge.dispute.created", disputeId, "needs_response");

        assertThat(deliver(event, sign(event, Instant.now(), TOP_UP_SECRET))).isEqualTo(400);

        assertNoWorkflow(disputeId);
    }

    private String dispute(String eventId, String type, String disputeId, String status) {
        return disputeEvent(
                eventId, type, disputeId, topUp.paymentIntentId(), 50000, "inr", status);
    }

    private static String disputeEvent(
            String eventId,
            String type,
            String disputeId,
            String paymentIntentId,
            long minorUnits,
            String currency,
            String status) {
        return event(
                eventId,
                type,
                """
                {"id": "%s", "object": "dispute", "amount": %d, "currency": "%s",
                 "payment_intent": "%s", "status": "%s", "reason": "fraudulent",
                 "created": %d, "evidence_details": {"due_by": %d}}
                """
                        .formatted(
                                disputeId,
                                minorUnits,
                                currency,
                                paymentIntentId,
                                status,
                                OPENED,
                                DUE_BY));
    }

    private int deliver(String payload) {
        return deliver(payload, sign(payload, Instant.now(), SECRET));
    }

    private int deliver(String payload, String signature) {
        return http.post()
                .uri(DisputeWebhookController.PATH)
                .header("Stripe-Signature", signature)
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .exchange((request, response) -> response.getStatusCode().value());
    }

    private String outcome(String eventId) {
        return db.select(PAYMENT_EVENT.OUTCOME)
                .from(PAYMENT_EVENT)
                .where(PAYMENT_EVENT.ID.eq(eventId))
                .fetchOne(PAYMENT_EVENT.OUTCOME);
    }

    /** Every DisputeChanged signal the dispute's workflow received, in order. */
    private List<News> news(String disputeId) {
        return temporal.fetchHistory(disputeId).getEvents().stream()
                .filter(HistoryEvent::hasWorkflowExecutionSignaledEventAttributes)
                .map(HistoryEvent::getWorkflowExecutionSignaledEventAttributes)
                .filter(signal -> signal.getSignalName().equals("DisputeChanged"))
                .map(this::news)
                .toList();
    }

    private News news(WorkflowExecutionSignaledEventAttributes signal) {
        return temporal.getOptions()
                .getDataConverter()
                .fromPayloads(0, Optional.of(signal.getInput()), News.class, News.class);
    }

    private void assertNoWorkflow(String disputeId) {
        assertThatThrownBy(() -> temporal.fetchHistory(disputeId))
                .hasMessageContaining("not found");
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
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("waited 10s").isLessThan(deadline);
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    private static String disputeId() {
        return "du_" + UUID.randomUUID().toString().replace("-", "");
    }
}
