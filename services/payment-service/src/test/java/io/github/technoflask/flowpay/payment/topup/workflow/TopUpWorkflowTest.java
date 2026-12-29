package io.github.technoflask.flowpay.payment.topup.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.ManualSettlement;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentStatus;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.RefundStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.AwaitingPayment;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.Failed;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.Refused;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.StartAnswer;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.StillWorking;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentCanceled;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentSucceeded;
import io.temporal.client.BatchRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.failure.ApplicationFailure;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * The top-up workflow on Temporal's in-process test server (S-19, S-20), driven through {@link
 * TemporalTopUpSaga} as the request handler drives it. wallet-service, Stripe and the Top-up row
 * are fakes that record what reached them; the workflow, its signals, Update, Query and timers are
 * real. Waiting for the result lets the test server skip time, so the 5-minute window and hours of
 * polling take milliseconds, and the fakes record the skipped clock to check the schedule.
 */
@ExtendWith(OutputCaptureExtension.class)
class TopUpWorkflowTest {

    private static final Duration WAIT = Duration.ofSeconds(10);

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

    @Test
    void opensTheFundingThenHandsBackTheClientSecret() {
        TopUp topUp = topUp("500.00");

        StartAnswer answer = saga.startOrAttach(topUp, WAIT);

        String pi = FakePayments.paymentIntentId(topUp.id());
        assertThat(answer).isEqualTo(new AwaitingPayment(FakePayments.secretOf(pi)));
        assertThat(wallet.openFundings)
                .containsExactly(
                        new OpenFundingRequest(topUp.id(), topUp.customerId(), "500.00", "INR"));
        assertThat(topUps.moves).containsExactly("awaitPayment " + pi);
        assertThat(saga.clientSecret(topUp.id())).isEqualTo(FakePayments.secretOf(pi));
    }

    @Test
    void aPaidTopUpFundsTheWallet() {
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);
        String pi = FakePayments.paymentIntentId(topUp.id());

        workflow(topUp).paymentSucceeded(new PaymentSucceeded(pi));
        awaitClose(topUp);

        assertThat(wallet.fundWallets).containsExactly(new FundWalletRequest(topUp.id()));
        assertThat(topUps.moves).containsExactly("awaitPayment " + pi, "paid", "funded");
        // Stripe's news is enough: no call back to Stripe.
        assertThat(payments.cancels).isEmpty();
        // Paid: there is nothing left to confirm.
        assertThat(saga.clientSecret(topUp.id())).isNull();
    }

    /**
     * The news can come before the workflow knows its own PaymentIntent: a recovered workflow is
     * given it while still replaying. Here it comes with the start, before any step has run.
     */
    @Test
    void aPaymentHeardBeforeThePaymentIntentIsKnownStillCounts() {
        TopUp topUp = topUp("500.00");
        String pi = FakePayments.paymentIntentId(topUp.id());
        TopUpWorkflow workflow =
                client.newWorkflowStub(
                        TopUpWorkflow.class,
                        WorkflowOptions.newBuilder()
                                .setWorkflowId(topUp.id().toString())
                                .setTaskQueue(TopUpWorkflow.TASK_QUEUE)
                                .build());

        BatchRequest start = client.newSignalWithStartRequest();
        start.add(
                workflow::run,
                new TopUpWorkflow.Input(topUp.id(), topUp.customerId(), "500.00", "INR", null));
        start.add(workflow::paymentSucceeded, new PaymentSucceeded(pi));
        client.signalWithStart(start);
        awaitClose(topUp);

        assertThat(topUps.moves).containsExactly("awaitPayment " + pi, "paid", "funded");
        // Not found out by asking Stripe once the window was over.
        assertThat(payments.cancels).isEmpty();
    }

    /** The same request twice: one workflow, one PaymentIntent, the same secret (S-19.2). */
    @Test
    void aRepeatAttachesToTheRunningWorkflow() {
        TopUp topUp = topUp("500.00");

        StartAnswer first = saga.startOrAttach(topUp, WAIT);
        StartAnswer second = saga.startOrAttach(topUp, WAIT);

        assertThat(second).isEqualTo(first);
        assertThat(payments.created).hasSize(1);
        assertThat(wallet.openFundings).hasSize(1);
    }

    @Test
    void aRefusedOpenFundingEndsItBeforeAnyPaymentIntent() {
        wallet.openFundingResult = OpenFundingResult.declined("WALLET_NOT_OPEN");
        TopUp topUp = topUp("500.00");

        StartAnswer answer = saga.startOrAttach(topUp, WAIT);
        awaitClose(topUp);

        assertThat(answer).isEqualTo(new Refused("WALLET_NOT_OPEN"));
        assertThat(topUps.moves).containsExactly("refuse WALLET_NOT_OPEN");
        assertThat(payments.created).isEmpty();
        assertThat(wallet.fundWallets).isEmpty();
    }

    /** A closed workflow is never started again; the caller answers from the row. */
    @Test
    void aClosedWorkflowIsNotStartedAgain() {
        wallet.openFundingResult = OpenFundingResult.declined("WALLET_NOT_OPEN");
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);
        awaitClose(topUp);

        StartAnswer again = saga.startOrAttach(topUp, WAIT);

        assertThat(again).isEqualTo(new StillWorking());
        assertThat(wallet.openFundings).hasSize(1);
    }

    @Test
    void anAnswerSlowerThanTheWaitIsStillWorking() throws InterruptedException {
        wallet.openFundingGate = new CountDownLatch(1);
        TopUp topUp = topUp("500.00");

        // Long enough for the start itself, which must succeed within the wait.
        StartAnswer answer = saga.startOrAttach(topUp, Duration.ofSeconds(3));

        assertThat(answer).isEqualTo(new StillWorking());
        // The workflow carries on: once wallet-service answers, the secret is there.
        wallet.openFundingGate.countDown();
        assertThat(saga.startOrAttach(topUp, WAIT)).isInstanceOf(AwaitingPayment.class);
    }

    /** Signals for another PaymentIntent are ignored; a repeated one changes nothing (S-19.7). */
    @Test
    void onlyItsOwnPaymentCountsAndOnlyOnce() {
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);
        String pi = FakePayments.paymentIntentId(topUp.id());
        TopUpWorkflow workflow = workflow(topUp);

        workflow.paymentSucceeded(new PaymentSucceeded("pi_someoneElses"));
        workflow.paymentCanceled(new PaymentCanceled("pi_someoneElses"));
        assertThat(saga.clientSecret(topUp.id())).isNotNull();

        workflow.paymentSucceeded(new PaymentSucceeded(pi));
        workflow.paymentSucceeded(new PaymentSucceeded(pi));
        awaitClose(topUp);

        assertThat(wallet.fundWallets).hasSize(1);
        assertThat(topUps.moves).containsExactly("awaitPayment " + pi, "paid", "funded");
    }

    /**
     * Nobody paid: after 5 minutes Stripe is asked to cancel, says cancelled, and only then is the
     * Funding released (S-18.10). The Top-up ends CANCELLED.
     */
    @Test
    void anUnpaidTopUpIsCancelledAtStripeThenItsFundingReleased() {
        TopUp topUp = topUp("500.00");
        long started = temporal.currentTimeMillis();
        saga.startOrAttach(topUp, WAIT);
        String pi = FakePayments.paymentIntentId(topUp.id());

        awaitClose(topUp);

        assertThat(payments.cancels).hasSize(1);
        assertThat(payments.cancels.getFirst().paymentIntentId()).isEqualTo(pi);
        assertThat(payments.cancels.getFirst().at() - started)
                .isGreaterThanOrEqualTo(PaymentWindow.DEFAULT.toMillis());
        assertThat(wallet.cancelFundings).containsExactly(new CancelFundingRequest(topUp.id()));
        assertThat(topUps.moves).containsExactly("awaitPayment " + pi, "cancel");
        assertThat(wallet.fundWallets).isEmpty();
        assertThat(saga.clientSecret(topUp.id())).isNull();
    }

    /**
     * The window comes from the workflow's input (S-25.5): a saga configured with 30 s cancels
     * after 30 s, not after the default 5 minutes.
     */
    @Test
    void theConfiguredWindowIsTheOneTheWorkflowWaits() {
        Duration window = Duration.ofSeconds(30);
        TemporalTopUpSaga shortSaga =
                new TemporalTopUpSaga(client, new PaymentWindow(window), new DeadWorkflows(client));
        TopUp topUp = topUp("500.00");
        long started = temporal.currentTimeMillis();
        shortSaga.startOrAttach(topUp, WAIT);

        awaitClose(topUp);

        long waited = payments.cancels.getFirst().at() - started;
        assertThat(waited).isGreaterThanOrEqualTo(window.toMillis());
        assertThat(waited).isLessThan(PaymentWindow.DEFAULT.toMillis());
    }

    /** The webhook never came, but the card was charged: Stripe's answer to the cancel says so. */
    @Test
    void aLostSucceededWebhookIsCaughtByTheTimeout() {
        payments.cancelAnswers.add(PaymentStatus.SUCCEEDED);
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);
        String pi = FakePayments.paymentIntentId(topUp.id());

        awaitClose(topUp);

        assertThat(wallet.fundWallets).containsExactly(new FundWalletRequest(topUp.id()));
        assertThat(wallet.cancelFundings).isEmpty();
        assertThat(topUps.moves).containsExactly("awaitPayment " + pi, "paid", "funded");
    }

    /** Stripe's cancel webhook before the timer is the confirmation: no call to Stripe. */
    @Test
    void aCanceledSignalCancelsWithoutAskingStripe() {
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);
        String pi = FakePayments.paymentIntentId(topUp.id());

        workflow(topUp).paymentCanceled(new PaymentCanceled(pi));
        awaitClose(topUp);

        assertThat(payments.cancels).isEmpty();
        assertThat(wallet.cancelFundings).containsExactly(new CancelFundingRequest(topUp.id()));
        assertThat(topUps.moves).containsExactly("awaitPayment " + pi, "cancel");
    }

    /**
     * Stripe refuses the cancel because the payment is processing: ask again after 1, 2, 4 …
     * minutes, at most an hour apart, alert after the 10th check, and keep going (S-20.4).
     */
    @Test
    void aProcessingPaymentIsPolledWithBackoffAndAlertsAfterTenChecks(CapturedOutput output) {
        payments.cancelAnswers.add(PaymentStatus.PROCESSING);
        for (int i = 0; i < 11; i++) {
            payments.statusAnswers.add(PaymentStatus.PROCESSING);
        }
        payments.statusAnswers.add(PaymentStatus.SUCCEEDED);
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);

        awaitClose(topUp);

        long cancelledAt = payments.cancels.getFirst().at();
        List<Long> minutesAfterCancel =
                payments.statusChecks.stream()
                        .map(at -> TimeUnit.MILLISECONDS.toMinutes(at - cancelledAt))
                        .toList();
        // Waits of 1, 2, 4, 8, 16, 32, then 60 each time.
        assertThat(minutesAfterCancel)
                .containsExactly(1L, 3L, 7L, 15L, 31L, 63L, 123L, 183L, 243L, 303L, 363L, 423L);
        assertThat(output.getAll()).containsOnlyOnce("still processing after 10 checks");
        assertThat(wallet.fundWallets).hasSize(1);
        assertThat(topUps.moves).endsWith("paid", "funded");
    }

    /** A processing payment that fails opens the PaymentIntent again: back to the cancel path. */
    @Test
    void aProcessingPaymentThatFailsIsCancelled() {
        payments.cancelAnswers.add(PaymentStatus.PROCESSING);
        payments.cancelAnswers.add(PaymentStatus.CANCELED);
        payments.statusAnswers.add(PaymentStatus.AWAITING_CUSTOMER);
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);

        awaitClose(topUp);

        assertThat(payments.cancels).hasSize(2);
        assertThat(wallet.cancelFundings).hasSize(1);
        assertThat(topUps.moves).endsWith("cancel");
    }

    /**
     * Stripe refuses our request to create the PaymentIntent: release Open Funding's reservation,
     * then FAILED, and the request handler hears "failed" (S-20.5).
     */
    @Test
    void aPaymentIntentStripeRefusesFailsTheTopUpAndReleasesItsFunding(CapturedOutput output) {
        payments.refuseToCreate = true;
        TopUp topUp = topUp("500.00");

        StartAnswer answer = saga.startOrAttach(topUp, WAIT);
        awaitClose(topUp);

        assertThat(answer).isEqualTo(new Failed());
        assertThat(wallet.cancelFundings).containsExactly(new CancelFundingRequest(topUp.id()));
        assertThat(topUps.moves).containsExactly("fail");
        assertThat(output.getAll()).contains("Stripe refused to create its PaymentIntent");
    }

    /**
     * Releasing the Funding finds money in the Wallet: a broken invariant, so a human is told and
     * the Top-up still ends as Stripe said (S-21.13).
     */
    @Test
    void aReleaseThatFindsTheFundingCompletedAlerts(CapturedOutput output) {
        wallet.cancelFundingOutcome = CancelFundingResult.Outcome.COMPLETED;
        TopUp topUp = topUp("500.00");
        saga.startOrAttach(topUp, WAIT);

        awaitClose(topUp);

        assertThat(wallet.cancelFundings).containsExactly(new CancelFundingRequest(topUp.id()));
        assertThat(topUps.moves).endsWith("cancel");
        assertThat(output.getAll()).contains("releasing its Funding found it COMPLETED");
    }

    private TopUpWorkflow workflow(TopUp topUp) {
        return client.newWorkflowStub(TopUpWorkflow.class, topUp.id().toString());
    }

    private void awaitClose(TopUp topUp) {
        client.newUntypedWorkflowStub(topUp.id().toString()).getResult(Void.class);
    }

    private static TopUp topUp(String amount) {
        return TopUp.create(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "key-" + UUID.randomUUID(),
                Money.parse(amount, Currency.INR),
                Instant.parse("2026-11-20T10:00:00Z"));
    }

    /** wallet-service's activities, answering as configured. */
    static class FakeWallet implements WalletActivities {

        final List<OpenFundingRequest> openFundings = new CopyOnWriteArrayList<>();
        final List<FundWalletRequest> fundWallets = new CopyOnWriteArrayList<>();
        final List<CancelFundingRequest> cancelFundings = new CopyOnWriteArrayList<>();
        volatile OpenFundingResult openFundingResult = OpenFundingResult.opened();
        volatile FundWalletResult fundWalletResult = FundWalletResult.completed();
        volatile CountDownLatch openFundingGate = new CountDownLatch(0);
        final AtomicInteger fundWalletOutages = new AtomicInteger();

        /** Calls, by name, that fail non-retryable, as no wallet-service answer would. */
        final Set<String> broken = ConcurrentHashMap.newKeySet();

        private void breakIfTold(String name) {
            if (broken.contains(name)) {
                throw ApplicationFailure.newNonRetryableFailure(
                        "wallet-service broke on " + name, "FundingNotFound");
            }
        }

        @Override
        public OpenFundingResult openFunding(OpenFundingRequest request) {
            breakIfTold("openFunding");
            try {
                openFundingGate.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (openFundings.stream().noneMatch(request::equals)) {
                openFundings.add(request);
            }
            return openFundingResult;
        }

        @Override
        public FundWalletResult fundWallet(FundWalletRequest request) {
            fundWallets.add(request);
            breakIfTold("fundWallet");
            if (fundWalletOutages.getAndUpdate(left -> Math.max(0, left - 1)) > 0) {
                throw new IllegalStateException("wallet-service is unavailable");
            }
            return fundWalletResult;
        }

        /** Overrides what Cancel Funding finds; unset, it answers like wallet-service. */
        volatile CancelFundingResult.@Nullable Outcome cancelFundingOutcome;

        /**
         * Like wallet-service: a Pending Funding is cancelled, and one a FundWallet declined stays
         * DECLINED.
         */
        @Override
        public CancelFundingResult cancelFunding(CancelFundingRequest request) {
            cancelFundings.add(request);
            breakIfTold("cancelFunding");
            CancelFundingResult.Outcome scripted = cancelFundingOutcome;
            if (scripted != null) {
                return new CancelFundingResult(scripted);
            }
            boolean declined =
                    !fundWallets.isEmpty()
                            && fundWalletResult.outcome() == FundWalletResult.Outcome.DECLINED;
            return new CancelFundingResult(
                    declined
                            ? CancelFundingResult.Outcome.DECLINED
                            : CancelFundingResult.Outcome.CANCELLED);
        }
    }

    /**
     * Stripe: one PaymentIntent per top-up id, like Stripe's idempotency key. Cancel and status
     * answer from scripts (cancel defaults to cancelled), and each call records the test server's
     * clock.
     */
    @RequiredArgsConstructor
    static class FakePayments implements PaymentActivities {

        record Cancel(String paymentIntentId, long at) {}

        final List<UUID> created = new CopyOnWriteArrayList<>();
        final List<Cancel> cancels = new CopyOnWriteArrayList<>();
        final List<Long> statusChecks = new CopyOnWriteArrayList<>();
        final Queue<PaymentStatus> cancelAnswers = new ConcurrentLinkedQueue<>();
        final Queue<PaymentStatus> statusAnswers = new ConcurrentLinkedQueue<>();
        volatile boolean refuseToCreate;

        /** Every RefundPayment call, retries included. */
        final List<UUID> refundCalls = new CopyOnWriteArrayList<>();

        /** The refunds Stripe holds, by idempotency key: a retry gets the same one. */
        final Map<String, Refund> refundsAtStripe = new ConcurrentHashMap<>();

        final List<Long> refundChecks = new CopyOnWriteArrayList<>();
        final Queue<RefundStatus> refundAnswers = new ConcurrentLinkedQueue<>();
        final Queue<RefundStatus> refundStatusAnswers = new ConcurrentLinkedQueue<>();
        final AtomicInteger refundOutagesAfterCreating = new AtomicInteger();
        volatile @Nullable String refundFailureType;

        /** Calls, by name, that fail non-retryable, in a way no code plans for, until removed. */
        final Set<String> broken = ConcurrentHashMap.newKeySet();

        private final LongSupplier clock;

        private void breakIfTold(String name) {
            if (broken.contains(name)) {
                throw ApplicationFailure.newNonRetryableFailure(
                        "Stripe answered nonsense to " + name, "SomethingNobodyExpected");
            }
        }

        static String refundId(UUID topUpId) {
            return "re_" + topUpId.toString().replace("-", "");
        }

        static String paymentIntentId(UUID topUpId) {
            return "pi_" + topUpId.toString().replace("-", "");
        }

        static String secretOf(String paymentIntentId) {
            return paymentIntentId + "_secret_test";
        }

        @Override
        public PaymentIntent createPaymentIntent(UUID topUpId, String amount, String currency) {
            breakIfTold("create");
            if (refuseToCreate) {
                throw ApplicationFailure.newNonRetryableFailure(
                        "Invalid API Key provided", PaymentActivitiesImpl.PAYMENT_GATEWAY_REJECTED);
            }
            created.add(topUpId);
            String id = paymentIntentId(topUpId);
            return new PaymentIntent(id, secretOf(id));
        }

        @Override
        public PaymentStatus cancelPaymentIntent(String paymentIntentId) {
            cancels.add(new Cancel(paymentIntentId, clock.getAsLong()));
            breakIfTold("cancel");
            PaymentStatus scripted = cancelAnswers.poll();
            return scripted != null ? scripted : PaymentStatus.CANCELED;
        }

        @Override
        public PaymentStatus paymentStatus(String paymentIntentId) {
            statusChecks.add(clock.getAsLong());
            breakIfTold("status");
            PaymentStatus scripted = statusAnswers.poll();
            if (scripted == null) {
                throw new IllegalStateException("No status scripted for check " + statusChecks);
            }
            return scripted;
        }

        /**
         * Like Stripe: one refund per key. An outage after creating models the reply lost on the
         * way back, so the activity is retried against a refund that already exists.
         */
        @Override
        public Refund refund(UUID topUpId, String paymentIntentId) {
            refundCalls.add(topUpId);
            String type = refundFailureType;
            if (type != null) {
                throw ApplicationFailure.newNonRetryableFailure("Stripe said no", type);
            }
            Refund refund =
                    refundsAtStripe.computeIfAbsent(
                            "refund-" + topUpId,
                            key -> {
                                RefundStatus scripted = refundAnswers.poll();
                                return new Refund(
                                        refundId(topUpId),
                                        scripted != null ? scripted : RefundStatus.SUCCEEDED,
                                        scripted == RefundStatus.FAILED ? "declined" : null);
                            });
            if (refundOutagesAfterCreating.getAndUpdate(left -> Math.max(0, left - 1)) > 0) {
                throw new IllegalStateException("Stripe timed out");
            }
            return refund;
        }

        /** Answers from the script; unscripted, the refund still stands as Stripe made it. */
        @Override
        public Refund refundStatus(String refundId) {
            refundChecks.add(clock.getAsLong());
            breakIfTold("refundStatus");
            RefundStatus scripted = refundStatusAnswers.poll();
            if (scripted != null) {
                return new Refund(
                        refundId,
                        scripted,
                        scripted == RefundStatus.FAILED ? "expired_or_canceled_card" : null);
            }
            return refundsAtStripe.values().stream()
                    .filter(refund -> refund.id().equals(refundId))
                    .findFirst()
                    .orElseThrow();
        }
    }

    /** The Top-up row's moves, in order. */
    static class RecordingTopUps implements TopUpActivities {

        final List<String> moves = new CopyOnWriteArrayList<>();

        /**
         * Moves, by name, that fail non-retryable (a state conflict, as a broken invariant would),
         * until removed.
         */
        final Set<String> broken = ConcurrentHashMap.newKeySet();

        private void attempt(String name, String move) {
            if (broken.contains(name)) {
                throw ApplicationFailure.newNonRetryableFailure(
                        "The row isn't where " + name + " expects it",
                        TopUpActivitiesImpl.TOP_UP_STATE_CONFLICT);
            }
            moves.add(move);
        }

        @Override
        public void refuse(UUID topUpId, String reason) {
            attempt("refuse", "refuse " + reason);
        }

        @Override
        public void awaitPayment(UUID topUpId, String paymentIntentId) {
            attempt("awaitPayment", "awaitPayment " + paymentIntentId);
        }

        @Override
        public void fail(UUID topUpId) {
            attempt("fail", "fail");
        }

        @Override
        public void cancel(UUID topUpId) {
            attempt("cancel", "cancel");
        }

        @Override
        public void paid(UUID topUpId) {
            attempt("paid", "paid");
        }

        @Override
        public void funded(UUID topUpId) {
            attempt("funded", "funded");
        }

        @Override
        public void refunding(UUID topUpId, String walletDeclineReason) {
            attempt("refunding", "refunding " + walletDeclineReason);
        }

        @Override
        public void refunded(UUID topUpId, String refundId) {
            attempt("refunded", "refunded " + refundId);
        }

        @Override
        public void refundFailed(UUID topUpId, @Nullable String refundId) {
            attempt("refundFailed", "refundFailed " + refundId);
        }

        @Override
        public void refundFailedAfterSuccess(UUID topUpId) {
            attempt("refundFailedAfterSuccess", "refundFailedAfterSuccess");
        }

        @Override
        public void disputed(UUID topUpId) {
            attempt("disputed", "disputed");
        }

        @Override
        public void needsAttention(UUID topUpId, String walletDeclineReason) {
            attempt("needsAttention", "needsAttention " + walletDeclineReason);
        }

        @Override
        public void refundedManually(UUID topUpId, ManualSettlement settlement) {
            attempt("refundedManually", "refundedManually " + settlement.reference());
        }
    }
}
