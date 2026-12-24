package io.github.technoflask.flowpay.payment.topup.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.uber.m3.tally.RootScopeBuilder;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentCanceled;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentSucceeded;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.FakePayments;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.FakeWallet;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflowTest.RecordingTopUps;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowFailedException;
import io.temporal.common.reporter.MicrometerClientStatsReporter;
import io.temporal.testing.TestEnvironmentOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Every step of the Top-up breaking: failing in a way no code plans for, which retrying would only
 * repeat. What must happen depends on what the step leaves behind: refund a charged card, keep
 * listening while the Customer may still pay, or alert and stop where an operator can resume it.
 * The compensations have their own test, {@link BrokenCompensationWorkflowTest}. Same fakes as
 * {@link TopUpWorkflowTest}.
 */
@ExtendWith(OutputCaptureExtension.class)
@Timeout(60)
class BrokenStepWorkflowTest {

    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final String STOPPED = "its workflow stopped at a step that broke";

    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    private TestWorkflowEnvironment temporal;
    private WorkflowClient client;
    private TemporalTopUpSaga saga;
    private FakeWallet wallet;
    private FakePayments payments;
    private RecordingTopUps topUps;

    @BeforeEach
    void startTemporal() {
        temporal =
                TestWorkflowEnvironment.newInstance(
                        TestEnvironmentOptions.newBuilder()
                                .setMetricsScope(
                                        new RootScopeBuilder()
                                                .reporter(
                                                        new MicrometerClientStatsReporter(metrics))
                                                .reportEvery(
                                                        com.uber.m3.util.Duration.ofMillis(10)))
                                .build());
        wallet = new FakeWallet();
        payments = new FakePayments(temporal::currentTimeMillis);
        topUps = new RecordingTopUps();
        Worker payment = temporal.newWorker(TopUpWorkflow.TASK_QUEUE);
        payment.registerWorkflowImplementationTypes(TopUpWorkflowImpl.class);
        payment.registerActivitiesImplementations(payments, topUps);
        temporal.newWorker(WalletActivities.TASK_QUEUE).registerActivitiesImplementations(wallet);
        temporal.start();
        client = temporal.getWorkflowClient();
        saga =
                new TemporalTopUpSaga(
                        client,
                        new PaymentWindow(PaymentWindow.DEFAULT),
                        new DeadWorkflows(client));
    }

    @AfterEach
    void stopTemporal() {
        temporal.close();
    }

    /**
     * Nothing holds these, so the workflow fails, and says so at once: the step, the cause, and the
     * way to resume it.
     */
    @ParameterizedTest
    @ValueSource(strings = {"openFunding", "refuse", "create", "fail", "awaitPayment"})
    void aStepOfTheStartBreakingAlertsAtOnceAndStops(String step, CapturedOutput output) {
        wallet.broken.add(step);
        payments.broken.add(step);
        topUps.broken.add(step);
        if (step.equals("refuse")) {
            wallet.openFundingResult = OpenFundingResult.declined("WALLET_NOT_OPEN");
        }
        payments.refuseToCreate = step.equals("fail");
        TopUp topUp = topUp();

        assertThatThrownBy(() -> saga.startOrAttach(topUp, WAIT))
                .isInstanceOf(IllegalStateException.class);

        assertStopped(topUp, output);
    }

    /** After the charge too: nothing is refunded behind an operator's back. */
    @ParameterizedTest
    @ValueSource(strings = {"paid", "funded"})
    void aMoveAfterTheChargeBreakingAlertsAtOnceAndStops(String step, CapturedOutput output) {
        topUps.broken.add(step);
        TopUp topUp = start();
        pay(topUp);

        assertStopped(topUp, output);
    }

    private void assertStopped(TopUp topUp, CapturedOutput output) {
        assertThatThrownBy(() -> awaitClose(topUp)).isInstanceOf(WorkflowFailedException.class);

        assertThat(output.getAll())
                .containsOnlyOnce(STOPPED)
                .contains("/v1/ops/top-ups/" + topUp.id() + "/recover");
        assertThat(payments.refundCalls).isEmpty();
        assertThat(wallet.cancelFundings).isEmpty();
    }

    /** The row moves before the release, so a row that can't move leaves the Funding alone. */
    @Test
    void aCancelThatCannotBeRecordedAlertsAndReleasesNothing(CapturedOutput output) {
        topUps.broken.add("cancel");
        TopUp topUp = start();

        assertThatThrownBy(() -> awaitClose(topUp)).isInstanceOf(WorkflowFailedException.class);

        assertThat(output.getAll()).containsOnlyOnce(STOPPED);
        assertThat(wallet.cancelFundings).isEmpty();
    }

    /** A release that is stuck leaves only headroom reserved: the Top-up already shows its end. */
    @Test
    void theRowIsCancelledHoweverLongTheReleaseTakes() {
        wallet.broken.add("cancelFunding");
        TopUp topUp = start();

        temporal.sleep(Duration.ofHours(2));

        assertThat(topUps.moves).last().isEqualTo("cancel");
        assertThat(wallet.cancelFundings).hasSizeGreaterThan(1);
        assertThat(status(topUp))
                .isEqualTo(WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING);
    }

    /** The card is charged and the Wallet can't be funded: the Customer is refunded at once. */
    @Test
    void fundWalletBreakingRefundsTheCustomer(CapturedOutput output) {
        wallet.broken.add("fundWallet");
        wallet.cancelFundingOutcome = CancelFundingResult.Outcome.CANCELLED;
        TopUp topUp = start();
        pay(topUp);

        awaitClose(topUp);

        assertThat(topUps.moves)
                .endsWith(
                        "paid",
                        "refunding " + TopUpWorkflowImpl.FUNDING_FAILED,
                        "refunded " + FakePayments.refundId(topUp.id()));
        assertThat(wallet.cancelFundings).containsExactly(new CancelFundingRequest(topUp.id()));
        assertThat(output.getAll())
                .containsOnlyOnce("funding its Wallet broke after the card was charged")
                .doesNotContain(STOPPED);
    }

    /** The Customer may still pay, so a broken cancel never closes: their payment still funds. */
    @Test
    void aPaymentStillFundsWhileTheCancelIsBroken(CapturedOutput output) {
        payments.broken.add("cancel");
        TopUp topUp = start();
        temporal.sleep(Duration.ofHours(50));
        assertThat(status(topUp))
                .isEqualTo(WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING);
        // At once, then once a day.
        assertThat(output.getAll().split("asking Stripe to settle PaymentIntent", -1)).hasSize(4);

        pay(topUp);
        awaitClose(topUp);

        assertThat(wallet.fundWallets).containsExactly(new FundWalletRequest(topUp.id()));
        assertThat(topUps.moves).endsWith("paid", "funded");
    }

    /** Fixed, the next call settles it: no deploy, no operator. */
    @Test
    void aCancelThatHealsMovesOnByItself() {
        payments.broken.add("cancel");
        TopUp topUp = start();
        temporal.sleep(Duration.ofHours(3));

        payments.broken.remove("cancel");
        awaitClose(topUp);

        assertThat(topUps.moves).last().isEqualTo("cancel");
        assertThat(wallet.cancelFundings).hasSize(1);
    }

    /** Stripe takes no cancel yet calls it unpaid, which makes no sense: wait, as for a break. */
    @Test
    void aCancelAnsweredWithUnpaidIsAskedAgain(CapturedOutput output) {
        payments.cancelAnswers.add(PaymentStatus.AWAITING_CUSTOMER);
        payments.cancelAnswers.add(PaymentStatus.CANCELED);
        TopUp topUp = start();

        awaitClose(topUp);

        assertThat(payments.cancels).hasSize(2);
        assertThat(output.getAll()).contains("accepted no cancel but says it is unpaid");
        assertThat(topUps.moves).last().isEqualTo("cancel");
    }

    /** The same for the status of a processing payment; Stripe's cancel webhook ends the wait. */
    @Test
    void aCancellationIsStillHeardWhileTheStatusIsBroken(CapturedOutput output) {
        payments.cancelAnswers.add(PaymentStatus.PROCESSING);
        payments.broken.add("status");
        TopUp topUp = start();
        temporal.sleep(Duration.ofHours(1));
        assertThat(payments.statusChecks).hasSizeGreaterThan(1);
        assertThat(output.getAll()).containsOnlyOnce("asking Stripe to settle PaymentIntent");

        workflow(topUp).paymentCanceled(new PaymentCanceled(pi(topUp)));
        awaitClose(topUp);

        assertThat(topUps.moves).last().isEqualTo("cancel");
    }

    /** Still processing for days: told after the tenth check, then once a day. */
    @Test
    void aPaymentProcessingForDaysAlertsEveryDay(CapturedOutput output) {
        payments.cancelAnswers.add(PaymentStatus.PROCESSING);
        for (int check = 0; check < 60; check++) {
            payments.statusAnswers.add(PaymentStatus.PROCESSING);
        }
        payments.statusAnswers.add(PaymentStatus.SUCCEEDED);
        TopUp topUp = start();

        awaitClose(topUp);

        assertThat(output.getAll())
                .contains("still processing after 10 checks")
                .contains("still processing after 34 checks")
                .contains("still processing after 58 checks");
        assertThat(output.getAll().split("still processing after", -1)).hasSize(4);
    }

    /** Paid, and Stripe's answer to our cancel is how we learned it: counted, for an alarm. */
    @Test
    void aPaymentNoWebhookToldUsAboutIsCounted() throws InterruptedException {
        payments.cancelAnswers.add(PaymentStatus.SUCCEEDED);
        awaitClose(start());

        assertThat(missedWebhooks(1)).isEqualTo(1);
    }

    @Test
    void aPaymentItsWebhookToldUsAboutIsNotCounted() throws InterruptedException {
        TopUp topUp = start();
        pay(topUp);
        awaitClose(topUp);

        assertThat(missedWebhooks(0)).isZero();
    }

    /** The counter, given time to reach the registry. */
    private double missedWebhooks(double expected) throws InterruptedException {
        double counted = 0;
        for (int i = 0; i < 40 && (counted == 0 || counted < expected); i++) {
            Thread.sleep(25);
            counted =
                    metrics.find(PaymentSettlement.WEBHOOK_MISSED).counters().stream()
                            .mapToDouble(counter -> counter.count())
                            .sum();
        }
        return counted;
    }

    private TopUp start() {
        TopUp topUp = topUp();
        saga.startOrAttach(topUp, WAIT);
        return topUp;
    }

    private static TopUp topUp() {
        return TopUp.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "key-" + UUID.randomUUID(),
                Money.parse("500.00", Currency.INR),
                Instant.parse("2026-12-24T10:00:00Z"));
    }

    private void pay(TopUp topUp) {
        workflow(topUp).paymentSucceeded(new PaymentSucceeded(pi(topUp)));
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

    private WorkflowExecutionStatus status(TopUp topUp) {
        return client.newUntypedWorkflowStub(topUp.id().toString()).describe().getStatus();
    }
}
