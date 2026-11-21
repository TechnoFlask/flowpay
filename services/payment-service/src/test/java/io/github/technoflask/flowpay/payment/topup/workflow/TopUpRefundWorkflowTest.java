package io.github.technoflask.flowpay.payment.topup.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.RefundStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentSucceeded;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.RefundFailed;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.FakePayments;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.FakeWallet;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.RecordingTopUps;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowFailedException;
import io.temporal.common.WorkflowExecutionHistory;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.testing.WorkflowReplayer;
import io.temporal.worker.Worker;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * The refund when the card was charged but the Wallet declined the Funding (#53, S-21), on
 * Temporal's in-process test server with the same fakes as {@link TopUpWorkflowTest}. The test
 * server skips time while a test waits, so the 30-day watch after a refund takes milliseconds.
 */
@ExtendWith(OutputCaptureExtension.class)
class TopUpRefundWorkflowTest {

    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final String DECLINE = "WALLET_NOT_OPEN";

    private TestWorkflowEnvironment temporal;
    private WorkflowClient client;
    private TemporalTopUpSaga saga;
    private FakeWallet wallet;
    private FakePayments payments;
    private RecordingTopUps topUps;

    @BeforeEach
    void startTemporal() {
        temporal = TestWorkflowEnvironment.newInstance();
        wallet = new FakeWallet();
        wallet.fundWalletResult = FundWalletResult.declined(DECLINE);
        payments = new FakePayments(temporal::currentTimeMillis);
        topUps = new RecordingTopUps();
        Worker payment = temporal.newWorker(TopUpWorkflow.TASK_QUEUE);
        payment.registerWorkflowImplementationTypes(TopUpWorkflowImpl.class);
        payment.registerActivitiesImplementations(payments, topUps);
        temporal.newWorker(WalletActivities.TASK_QUEUE).registerActivitiesImplementations(wallet);
        temporal.start();
        client = temporal.getWorkflowClient();
        saga = new TemporalTopUpSaga(client);
    }

    @AfterEach
    void stopTemporal() {
        temporal.close();
    }

    /**
     * REFUNDING before the refund, REFUNDED on Stripe's success, then 30 days' watch and one last
     * look at Stripe before the workflow closes (S-21.1, S-21.6).
     */
    @Test
    void aDeclineAfterPaymentIsRefundedThenWatchedThirtyDays() {
        TopUp topUp = paid();
        long paidAt = temporal.currentTimeMillis();

        awaitClose(topUp);

        String re = FakePayments.refundId(topUp.id());
        assertThat(topUps.moves)
                .containsExactly(
                        "awaitPayment " + pi(topUp),
                        "paid",
                        "refunding " + DECLINE,
                        "refunded " + re);
        assertThat(payments.refundsAtStripe).hasSize(1);
        assertThat(payments.refundChecks).hasSize(1);
        assertThat(payments.refundChecks.getFirst() - paidAt)
                .isGreaterThanOrEqualTo(RefundCompensation.LATE_FAILURE_WINDOW.toMillis());
    }

    /**
     * The saga unwinds every step it registered, in reverse (S-21.13): the refund for the charge,
     * then the release for Open Funding, which a declined FundWallet already ended. That is no
     * anomaly, so nobody is told.
     */
    @Test
    void theSagaRefundsTheChargeThenReleasesTheFunding(CapturedOutput output) {
        TopUp topUp = paid();

        awaitClose(topUp);

        assertThat(payments.refundsAtStripe).hasSize(1);
        assertThat(wallet.cancelFundings).containsExactly(new CancelFundingRequest(topUp.id()));
        assertThat(output.getAll()).doesNotContain("releasing its Funding found it");
    }

    /**
     * A compensation that breaks an invariant stops the saga where it is, so nothing after it runs
     * on a state nobody understands, and the workflow fails as it would anywhere else, rather than
     * hanging on a workflow task that can't complete. This also shows the order: the refund ran
     * first, and the release never ran.
     */
    @Test
    @Timeout(30)
    void aCompensationThatBreaksStopsTheSagaAndFailsTheWorkflow() {
        payments.refundFailureType = "SomethingNobodyExpected";
        TopUp topUp = paid();

        assertThatThrownBy(() -> awaitClose(topUp)).isInstanceOf(WorkflowFailedException.class);

        assertThat(payments.refundCalls).hasSize(1);
        assertThat(wallet.cancelFundings).isEmpty();
        assertThat(topUps.moves).last().isEqualTo("refunding " + DECLINE);
    }

    /** The reply to the refund is lost and the activity retried: Stripe still holds one refund. */
    @Test
    void aRetriedRefundIsStillOneRefund() {
        payments.refundOutagesAfterCreating.set(2);
        TopUp topUp = paid();

        awaitClose(topUp);

        assertThat(payments.refundCalls).hasSize(3);
        assertThat(payments.refundsAtStripe).hasSize(1);
        assertThat(topUps.moves).containsOnlyOnce("refunding " + DECLINE);
        assertThat(topUps.moves).last().isEqualTo("refunded " + FakePayments.refundId(topUp.id()));
    }

    /** wallet-service down is infrastructure: FundWallet is retried, and nothing is refunded. */
    @Test
    void walletServiceDownIsRetriedAndNeverRefunded() {
        wallet.fundWalletResult = FundWalletResult.completed();
        wallet.fundWalletOutages.set(3);
        TopUp topUp = paid();

        awaitClose(topUp);

        assertThat(wallet.fundWallets).hasSize(4);
        assertThat(payments.refundCalls).isEmpty();
        assertThat(topUps.moves).endsWith("paid", "funded");
    }

    /** A {@code refund.failed} days after the success: REFUND_FAILED and an alert (S-21.6). */
    @Test
    void aRefundFailingDaysLaterEndsRefundFailed(CapturedOutput output) {
        TopUp topUp = paid();
        String re = FakePayments.refundId(topUp.id());
        temporal.sleep(Duration.ofDays(4));

        workflow(topUp).refundFailed(new RefundFailed(re, "expired_or_canceled_card"));
        awaitClose(topUp);

        assertThat(topUps.moves).endsWith("refunded " + re, "refundFailedAfterSuccess");
        assertThat(output.getAll())
                .contains("pay it back by hand")
                .contains("expired_or_canceled_card");
    }

    /** A lost {@code refund.failed}: the last look at Stripe after 30 days catches it. */
    @Test
    void aLostLateFailureIsCaughtByTheLastLook() {
        payments.refundStatusAnswers.add(RefundStatus.FAILED);
        TopUp topUp = paid();

        awaitClose(topUp);

        assertThat(topUps.moves).last().isEqualTo("refundFailedAfterSuccess");
    }

    /** Pending: #52's backoff, an alert after 10 checks, then Stripe's success (S-21.7). */
    @Test
    void aPendingRefundIsPolledWithBackoffAndAlertsAfterTenChecks(CapturedOutput output) {
        payments.refundAnswers.add(RefundStatus.PENDING);
        for (int i = 0; i < 11; i++) {
            payments.refundStatusAnswers.add(RefundStatus.PENDING);
        }
        payments.refundStatusAnswers.add(RefundStatus.SUCCEEDED);
        TopUp topUp = paid();

        awaitClose(topUp);

        // Twelve checks while pending, then the last look after the 30-day watch.
        assertThat(payments.refundChecks).hasSize(13);
        assertThat(output.getAll()).containsOnlyOnce("still pending after 10 checks");
        assertThat(topUps.moves).contains("refunded " + FakePayments.refundId(topUp.id()));
    }

    /** Stripe's failure while the refund is pending ends the wait without asking Stripe. */
    @Test
    void aFailedSignalWhilePendingEndsRefundFailed() {
        payments.refundAnswers.add(RefundStatus.PENDING);
        TopUp topUp = paid();
        String re = FakePayments.refundId(topUp.id());
        temporal.sleep(Duration.ofSeconds(30));

        workflow(topUp).refundFailed(new RefundFailed(re, "lost_or_stolen_card"));
        awaitClose(topUp);

        assertThat(payments.refundChecks).isEmpty();
        assertThat(topUps.moves).last().isEqualTo("refundFailed " + re);
    }

    /** A refund cancelled from the dashboard is a failed refund (S-21.8). */
    @Test
    void aCanceledRefundEndsRefundFailed() {
        payments.refundAnswers.add(RefundStatus.CANCELED);
        TopUp topUp = paid();

        awaitClose(topUp);

        assertThat(topUps.moves)
                .last()
                .isEqualTo("refundFailed " + FakePayments.refundId(topUp.id()));
    }

    /** A disputed charge isn't refunded: the dispute brings the money back (S-21.5). */
    @Test
    void aDisputedChargeEndsDisputedWithoutARefund(CapturedOutput output) {
        payments.refundFailureType = PaymentActivitiesImpl.CHARGE_DISPUTED;
        TopUp topUp = paid();

        awaitClose(topUp);

        assertThat(topUps.moves).endsWith("refunding " + DECLINE, "disputed");
        assertThat(output.getAll()).contains("Don't pay the Customer by hand");
    }

    /** Stripe refuses our refund request: REFUND_FAILED with no refund id (S-21.3). */
    @Test
    void aRefundStripeRefusesEndsRefundFailed() {
        payments.refundFailureType = PaymentActivitiesImpl.PAYMENT_GATEWAY_REJECTED;
        TopUp topUp = paid();

        awaitClose(topUp);

        assertThat(topUps.moves).endsWith("refunding " + DECLINE, "refundFailed null");
    }

    /**
     * Histories recorded under #52's code replay on this one (S-21.11): a decline after payment
     * still fails the old way, and a funded Top-up never reaches the versioned branch.
     */
    @Test
    void historiesFromBeforeTheRefundStillReplay() throws Exception {
        WorkflowReplayer.replayWorkflowExecution(
                history("funding-declined-before-refund.json"), TopUpWorkflowImpl.class);
        WorkflowReplayer.replayWorkflowExecution(
                history("funded-before-refund.json"), TopUpWorkflowImpl.class);
    }

    /**
     * The saga's own path, recorded (S-21.13): refund, REFUNDED, release, then the 30-day watch. A
     * change that reorders the compensations, or adds a command, fails here before it can strand a
     * workflow in flight.
     */
    @Test
    void theSagasRefundStillReplays() throws Exception {
        WorkflowReplayer.replayWorkflowExecution(
                history("refunded-by-saga.json"), TopUpWorkflowImpl.class);
    }

    /** A Top-up whose card was charged: the workflow goes on to FundWallet. */
    private TopUp paid() {
        TopUp topUp =
                TopUp.create(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "key-" + UUID.randomUUID(),
                        Money.parse("500.00", Currency.INR),
                        Instant.parse("2026-11-21T10:00:00Z"));
        saga.startOrAttach(topUp, WAIT);
        workflow(topUp).paymentSucceeded(new PaymentSucceeded(pi(topUp)));
        return topUp;
    }

    private static String pi(TopUp topUp) {
        return FakePayments.paymentIntentId(topUp.id());
    }

    private TopUpWorkflow workflow(TopUp topUp) {
        return client.newWorkflowStub(TopUpWorkflow.class, topUp.id().toString());
    }

    private void awaitClose(TopUp topUp) {
        client.newUntypedWorkflowStub(topUp.id().toString()).getResult(Void.class);
    }

    private static WorkflowExecutionHistory history(String name) throws IOException {
        try (InputStream in =
                TopUpRefundWorkflowTest.class.getResourceAsStream("/histories/" + name)) {
            if (in == null) {
                throw new IOException("No recorded history " + name);
            }
            return WorkflowExecutionHistory.fromJson(
                    new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }
}
