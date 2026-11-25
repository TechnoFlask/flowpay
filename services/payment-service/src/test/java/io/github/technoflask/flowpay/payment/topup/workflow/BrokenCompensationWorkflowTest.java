package io.github.technoflask.flowpay.payment.topup.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.HeldRefundDecision;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentSucceeded;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.FakePayments;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.FakeWallet;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.RecordingTopUps;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Compensations that break in a way nobody planned for (S-21.14): the refund is held for an
 * operator, REFUND_NEEDS_ATTENTION, and the release is called again until wallet-service answers.
 * Either way the workflow stays open, so a charged card is never forgotten. Same fakes as {@link
 * TopUpWorkflowTest}.
 */
@ExtendWith(OutputCaptureExtension.class)
@Timeout(60)
class BrokenCompensationWorkflowTest {

    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final String DECLINE = "WALLET_NOT_OPEN";

    /** A failure type no code names: the refund activity broke, not Stripe's "no". */
    private static final String UNEXPECTED = "SomethingNobodyExpected";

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
        saga = new TemporalTopUpSaga(client, new PaymentWindow(PaymentWindow.DEFAULT));
    }

    @AfterEach
    void stopTemporal() {
        temporal.close();
    }

    /**
     * The refund breaks: REFUND_NEEDS_ATTENTION and an alert, and the workflow waits. The release
     * waits too: the saga is still on the refund.
     */
    @Test
    void aRefundThatBreaksIsHeldForAnOperator(CapturedOutput output) {
        payments.refundFailureType = UNEXPECTED;
        TopUp topUp = paid();

        awaitHeld(topUp, 1);

        assertThat(topUps.moves).endsWith("refunding " + DECLINE, "needsAttention " + DECLINE);
        assertThat(output.getAll()).contains("its refund broke").contains(UNEXPECTED);
        assertThat(wallet.cancelFundings).isEmpty();
        assertThat(status(topUp))
                .isEqualTo(WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING);
    }

    /** Fixed, then retried: REFUNDING, the refund, REFUNDED, then the release and the watch. */
    @Test
    void aRetryAfterTheFixRefundsThenReleases() {
        payments.refundFailureType = UNEXPECTED;
        TopUp topUp = paid();
        awaitHeld(topUp, 1);
        payments.refundFailureType = null;

        assertThat(saga.decideHeldRefund(topUp.id(), HeldRefundDecision.RETRY)).isTrue();
        // The Update answers once the row is back to REFUNDING.
        assertThat(topUps.moves).last().isEqualTo("refunding " + DECLINE);
        awaitClose(topUp);

        assertThat(topUps.moves)
                .endsWith(
                        "needsAttention " + DECLINE,
                        "refunding " + DECLINE,
                        "refunded " + FakePayments.refundId(topUp.id()));
        assertThat(payments.refundsAtStripe).hasSize(1);
        assertThat(wallet.cancelFundings).containsExactly(new CancelFundingRequest(topUp.id()));
    }

    /** A retry that breaks again holds again, with a fresh alert; then ops pays by hand. */
    @Test
    void aRetryThatBreaksAgainIsHeldAgain(CapturedOutput output) {
        payments.refundFailureType = UNEXPECTED;
        TopUp topUp = paid();
        awaitHeld(topUp, 1);

        assertThat(saga.decideHeldRefund(topUp.id(), HeldRefundDecision.RETRY)).isTrue();
        awaitHeld(topUp, 2);
        assertThat(output.getAll().split("its refund broke", -1)).hasSize(3);

        assertThat(saga.decideHeldRefund(topUp.id(), HeldRefundDecision.SETTLE_MANUALLY)).isTrue();
        awaitClose(topUp);

        assertThat(payments.refundCalls).hasSize(2);
        assertThat(topUps.moves).last().isEqualTo("refundedManually");
        assertThat(wallet.cancelFundings).hasSize(1);
    }

    /** Paid by hand: REFUNDED_MANUALLY, no refund at Stripe, and the release runs. */
    @Test
    void aManualSettlementEndsItAndReleasesTheFunding() {
        payments.refundFailureType = UNEXPECTED;
        TopUp topUp = paid();
        awaitHeld(topUp, 1);

        assertThat(saga.decideHeldRefund(topUp.id(), HeldRefundDecision.SETTLE_MANUALLY)).isTrue();
        assertThat(topUps.moves).last().isEqualTo("refundedManually");
        awaitClose(topUp);

        assertThat(payments.refundsAtStripe).isEmpty();
        assertThat(wallet.cancelFundings).containsExactly(new CancelFundingRequest(topUp.id()));
    }

    /** Nobody acts: the alert repeats every day, and the hold has no end of its own. */
    @Test
    void anUnattendedHoldAlertsEveryDay(CapturedOutput output) {
        payments.refundFailureType = UNEXPECTED;
        TopUp topUp = paid();
        awaitHeld(topUp, 1);

        temporal.sleep(RefundAttention.REMINDER.multipliedBy(3).plusHours(1));

        assertThat(output.getAll())
                .contains("waited 24 hours")
                .contains("waited 48 hours")
                .contains("waited 72 hours");
        assertThat(status(topUp))
                .isEqualTo(WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING);
    }

    /** The very first move breaking still holds: from PAID, and no refund was asked for. */
    @Test
    void theFirstMoveBreakingIsHeldToo() {
        topUps.broken.add("refunding");
        TopUp topUp = paid();
        awaitHeld(topUp, 1);
        assertThat(payments.refundCalls).isEmpty();
        topUps.broken.remove("refunding");

        assertThat(saga.decideHeldRefund(topUp.id(), HeldRefundDecision.RETRY)).isTrue();
        awaitClose(topUp);

        assertThat(topUps.moves)
                .endsWith(
                        "paid",
                        "needsAttention " + DECLINE,
                        "refunding " + DECLINE,
                        "refunded " + FakePayments.refundId(topUp.id()));
    }

    /** Marking the hold is best effort: if that breaks too, the workflow holds and says so. */
    @Test
    void markingTheHoldBreakingStillHolds(CapturedOutput output) {
        payments.refundFailureType = UNEXPECTED;
        topUps.broken.add("needsAttention");
        TopUp topUp = paid();

        await(() -> output.getAll().contains("and so did marking it REFUND_NEEDS_ATTENTION"));
        payments.refundFailureType = null;
        topUps.broken.remove("needsAttention");

        assertThat(saga.decideHeldRefund(topUp.id(), HeldRefundDecision.RETRY)).isTrue();
        awaitClose(topUp);
        assertThat(topUps.moves).last().isEqualTo("refunded " + FakePayments.refundId(topUp.id()));
    }

    /** No refund is held, so a decision is refused: while running, and once closed. */
    @Test
    void aDecisionWithoutAHeldRefundIsRefused() {
        TopUp topUp = paid();
        assertThat(saga.decideHeldRefund(topUp.id(), HeldRefundDecision.RETRY)).isFalse();

        awaitClose(topUp);

        assertThat(saga.decideHeldRefund(topUp.id(), HeldRefundDecision.SETTLE_MANUALLY)).isFalse();
        assertThat(topUps.moves).doesNotContain("needsAttention " + DECLINE);
    }

    /**
     * The release fails outright: the workflow alerts, stays open, and calls again. Once
     * wallet-service answers, the next call moves it on by itself: no deploy, no reset.
     */
    @Test
    void aReleaseThatFailsIsCalledAgainUntilWalletServiceAnswers(CapturedOutput output) {
        wallet.cancelFundingFailureType = "FundingNotFound";
        TopUp topUp = paid();
        await(() -> !wallet.cancelFundings.isEmpty());
        assertThat(status(topUp))
                .isEqualTo(WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING);
        assertThat(output.getAll())
                .contains("releasing its Funding failed")
                .contains("FundingNotFound");

        wallet.cancelFundingFailureType = null;
        awaitClose(topUp);

        assertThat(wallet.cancelFundings).hasSize(2);
        assertThat(output.getAll()).contains("released after 1 failed calls");
        assertThat(topUps.moves).last().isEqualTo("refunded " + FakePayments.refundId(topUp.id()));
    }

    /** Still failing: called again at most hourly, and the alert repeats every day, with no end. */
    @Test
    void aReleaseThatKeepsFailingAlertsEveryDay(CapturedOutput output) {
        wallet.cancelFundingFailureType = "FundingNotFound";
        TopUp topUp = paid();
        await(() -> !wallet.cancelFundings.isEmpty());

        temporal.sleep(FundingRelease.REMINDER.multipliedBy(2).plusHours(2));

        assertThat(output.getAll())
                .contains("still failing after 24 hours")
                .contains("still failing after 48 hours");
        // A minute, doubling to an hour, then hourly: about 50 calls in two days.
        assertThat(wallet.cancelFundings).hasSizeBetween(45, 60);
        assertThat(status(topUp))
                .isEqualTo(WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING);
    }

    /** A Top-up whose card was charged: the workflow goes on to FundWallet, which declines. */
    private TopUp paid() {
        TopUp topUp =
                TopUp.create(
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        "key-" + UUID.randomUUID(),
                        Money.parse("500.00", Currency.INR),
                        Instant.parse("2026-11-21T10:00:00Z"));
        saga.startOrAttach(topUp, WAIT);
        client.newWorkflowStub(TopUpWorkflow.class, topUp.id().toString())
                .paymentSucceeded(new PaymentSucceeded(FakePayments.paymentIntentId(topUp.id())));
        return topUp;
    }

    /** Until the row has been marked held {@code times} times. */
    private void awaitHeld(TopUp topUp, int times) {
        String held = "needsAttention " + DECLINE;
        await(() -> topUps.moves.stream().filter(held::equals).count() >= times);
    }

    private void awaitClose(TopUp topUp) {
        client.newUntypedWorkflowStub(topUp.id().toString()).getResult(Void.class);
    }

    private WorkflowExecutionStatus status(TopUp topUp) {
        return client.newUntypedWorkflowStub(topUp.id().toString()).describe().getStatus();
    }

    /** Real time, not the test server's: the workflow's worker runs on its own threads. */
    private static void await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("waited %s", WAIT).isLessThan(deadline);
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }
}
