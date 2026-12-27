package io.github.technoflask.flowpay.payment.dispute.workflow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.HoldForDisputeRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivityFailures;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeNews;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeProvider.Reported;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeSaga.HeldStepDecision;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeWorkflow.News;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.temporal.api.enums.v1.WorkflowExecutionStatus;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowFailedException;
import io.temporal.failure.ApplicationFailure;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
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
 * The Dispute workflow (S-22) on Temporal's test server, started and woken through the real adapter
 * ({@link TemporalDisputeSaga}), with fakes for the record, the Top-up, Stripe and wallet-service.
 * Every fake writes to one {@link #steps} list, so the order of the money and the status is
 * visible.
 */
@ExtendWith(OutputCaptureExtension.class)
@Timeout(60)
class DisputeWorkflowTest {

    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final String DISPUTE = "du_test";
    private static final Instant OPENED = Instant.parse("2026-11-23T10:00:00Z");

    private final List<String> steps = new CopyOnWriteArrayList<>();
    private TestWorkflowEnvironment temporal;
    private WorkflowClient client;
    private TemporalDisputeSaga saga;
    private FakeDisputes disputes;
    private FakeHolds holds;
    private UUID topUpId;

    @BeforeEach
    void startTemporal() {
        temporal = TestWorkflowEnvironment.newInstance();
        disputes = new FakeDisputes(steps);
        holds = new FakeHolds(steps);
        Worker payment = temporal.newWorker(DisputeWorkflow.TASK_QUEUE);
        payment.registerWorkflowImplementationTypes(DisputeWorkflowImpl.class);
        payment.registerActivitiesImplementations(disputes);
        temporal.newWorker(WalletActivities.TASK_QUEUE).registerActivitiesImplementations(holds);
        temporal.start();
        client = temporal.getWorkflowClient();
        saga = new TemporalDisputeSaga(client);
        topUpId = UUID.randomUUID();
    }

    @AfterEach
    void stopTemporal() {
        temporal.close();
    }

    /** A FUNDED Top-up: the dispute is recorded and alerted, the money held, and it waits. */
    @Test
    void anOpenDisputeOnAFundedTopUpHoldsItsAmount(CapturedOutput output) {
        tell(DisputeStatus.OPEN, "300.00");

        await(() -> steps.contains("held 300.00"));

        assertThat(steps).containsExactly("record OPEN", "hold 300.00", "held 300.00");
        assertThat(output.getAll()).contains("Stripe dispute " + DISPUTE + " opened");
        assertThat(status()).isEqualTo(WorkflowExecutionStatus.WORKFLOW_EXECUTION_STATUS_RUNNING);
    }

    /** More disputed than the Top-up charged: only the Top-up's amount is asked for (S-22.3). */
    @Test
    void theHoldIsCappedAtTheTopUpsAmount() {
        tell(DisputeStatus.OPEN, "520.00");

        await(() -> steps.contains("held 500.00"));

        assertThat(holds.holdRequests)
                .containsExactly(new HoldForDisputeRequest(DISPUTE, topUpId, "500.00", "INR"));
        assertThat(disputes.shortfall()).isEqualTo("20.00");
    }

    /** Won: the hold is released, then WON is written, last; the run ends. */
    @Test
    void aWinReleasesTheHoldThenRecordsWon() {
        tell(DisputeStatus.OPEN, "500.00");
        await(() -> steps.contains("held 500.00"));

        tell(DisputeStatus.WON, "500.00");
        awaitClose();

        assertThat(steps).endsWith("held 500.00", "release", "move WON");
    }

    /** Lost: the hold is forfeited, LOST is written last, and the shortfall is alerted. */
    @Test
    void aLossForfeitsTheHoldThenRecordsLost(CapturedOutput output) {
        holds.mainBalance = Money.parse("200.00", Currency.INR);
        tell(DisputeStatus.OPEN, "500.00");
        await(() -> steps.contains("held 200.00"));

        tell(DisputeStatus.LOST, "500.00");
        awaitClose();

        assertThat(steps).endsWith("held 200.00", "forfeit", "move LOST");
        assertThat(output.getAll()).contains("closed LOST").contains("shortfall 300.00 INR");
    }

    /** closed / lost seen first: recorded OPEN, held, forfeited, then LOST (S-22.4). */
    @Test
    void aLossSeenFirstHoldsThenForfeits() {
        tell(DisputeStatus.LOST, "500.00");
        awaitClose();

        assertThat(steps)
                .containsExactly(
                        "record OPEN", "hold 500.00", "held 500.00", "forfeit", "move LOST");
    }

    /** closed / won seen first: nothing was held, so no money moves (S-22.4). */
    @Test
    void aWinSeenFirstMovesNoMoney() {
        tell(DisputeStatus.WON, "500.00");
        awaitClose();

        assertThat(steps).containsExactly("record WON");
        assertThat(holds.holdRequests).isEmpty();
    }

    /**
     * The Top-up is behind (AWAITING_PAYMENT, then PAID): the hold waits until it is FUNDED, since
     * Stripe only disputes a charge that succeeded.
     */
    @Test
    void anInFlightTopUpIsWaitedOnBeforeTheHold() {
        disputes.topUpStates.addAll(
                List.of(TopUpState.AWAITING_PAYMENT, TopUpState.PAID, TopUpState.FUNDED));
        tell(DisputeStatus.OPEN, "500.00");

        await(() -> disputes.topUpReads >= 1);
        assertThat(holds.holdRequests).isEmpty();
        temporal.sleep(Duration.ofMinutes(5));
        await(() -> steps.contains("held 500.00"));

        assertThat(disputes.topUpReads).isEqualTo(3);
    }

    /** An inquiry holds nothing; when no webhook says it escalated, the fetch finds it (S-22.7). */
    @Test
    void anInquiryHoldsNothingUntilTheFetchFindsItEscalated() {
        tell(DisputeStatus.INQUIRY, "500.00");
        await(() -> disputes.topUpReads >= 1);
        assertThat(holds.holdRequests).isEmpty();

        disputes.fetchAnswer = new Reported(DisputeStatus.OPEN, "needs_response");
        temporal.sleep(DisputeWorkflowImpl.FIRST_FETCH.plusMinutes(1));
        await(() -> steps.contains("held 500.00"));

        assertThat(steps)
                .containsSubsequence("record INQUIRY", "fetch", "move OPEN", "hold 500.00");
    }

    /** A status the fetch can't map alerts and changes nothing. */
    @Test
    void aFetchedStatusWeDontKnowAlertsAndChangesNothing(CapturedOutput output) {
        tell(DisputeStatus.OPEN, "500.00");
        await(() -> steps.contains("held 500.00"));
        disputes.fetchAnswer = new Reported(null, "brand_new_status");

        temporal.sleep(DisputeWorkflowImpl.FIRST_FETCH.plusMinutes(1));
        // Alerted after the fetch has returned, so seeing the fetch isn't enough.
        await(() -> output.getAll().contains("brand_new_status"));

        assertThat(steps).contains("fetch");
        assertThat(disputes.status()).isEqualTo(DisputeStatus.OPEN);
    }

    /** REFUNDED: no hold; a human is told to send the refund, and again at the close. */
    @Test
    void aRefundedTopUpHoldsNothingAndAlertsAtOpenAndClose(CapturedOutput output) {
        disputes.topUpStates.add(TopUpState.REFUNDED);
        tell(DisputeStatus.OPEN, "500.00");
        await(() -> output.getAll().contains("Send the refund to Stripe as evidence"));

        tell(DisputeStatus.LOST, "500.00");
        awaitClose();

        assertThat(holds.holdRequests).isEmpty();
        assertThat(steps).containsExactly("record OPEN", "move LOST");
        assertThat(output.getAll()).contains("the Customer has been paid twice");
    }

    /** REFUND_FAILED: told at once not to pay by hand, or the Customer is paid twice. */
    @Test
    void aTopUpWhoseRefundFailedWarnsAgainstPayingByHand(CapturedOutput output) {
        disputes.topUpStates.add(TopUpState.REFUND_FAILED);
        tell(DisputeStatus.OPEN, "500.00");
        await(() -> output.getAll().contains("don't pay them by hand while it is open"));

        tell(DisputeStatus.LOST, "500.00");
        awaitClose();

        assertThat(holds.holdRequests).isEmpty();
        assertThat(output.getAll()).contains("their bank repaid them, so we no longer owe them");
    }

    /** DISPUTED and won: the Customer never got the money, so a human refunds them. */
    @Test
    void aDisputedTopUpWonAlertsThatARefundIsOwed(CapturedOutput output) {
        disputes.topUpStates.add(TopUpState.DISPUTED);
        tell(DisputeStatus.WON, "500.00");
        awaitClose();

        assertThat(output.getAll()).contains("the Customer never got the money: refund them now");
    }

    /**
     * wallet-service refuses the hold for good: alert and wait for an operator; once the data is
     * fixed, a retry holds.
     */
    @Test
    void aRefusedHoldWaitsForAnOperatorAndARetryHolds(CapturedOutput output) {
        holds.holdFailureType = WalletActivityFailures.DISPUTE_HOLD_MISMATCH;
        tell(DisputeStatus.OPEN, "500.00");
        await(() -> output.getAll().contains("wallet-service refused HoldForDispute"));
        assertThat(output.getAll()).contains("DisputeHoldMismatch");
        holds.holdFailureType = null;

        assertThat(saga.decideHeldStep(DISPUTE, HeldStepDecision.RETRY)).isTrue();
        await(() -> steps.contains("held 500.00"));

        assertThat(holds.holdRequests).hasSize(2);
    }

    /** Skipped, as settled by hand: no hold recorded; the loss writes LOST and says so. */
    @Test
    void aSkippedHoldLeavesTheMoneyToTheOperator(CapturedOutput output) {
        holds.holdFailureType = WalletActivityFailures.DISPUTE_HOLD_MISMATCH;
        tell(DisputeStatus.OPEN, "500.00");
        await(() -> output.getAll().contains("wallet-service refused HoldForDispute"));

        assertThat(saga.decideHeldStep(DISPUTE, HeldStepDecision.SKIP)).isTrue();
        tell(DisputeStatus.LOST, "500.00");
        awaitClose();

        assertThat(steps).containsExactly("record OPEN", "hold 500.00", "move LOST");
        assertThat(output.getAll()).contains("an operator settled a money step by hand");
        assertThat(saga.decideHeldStep(DISPUTE, HeldStepDecision.SKIP)).isFalse();
    }

    /** A late win (S-22.5): a new run on a LOST record writes WON and alerts; no money moves. */
    @Test
    void aLateWinAlertsAndMovesNoMoney(CapturedOutput output) {
        tell(DisputeStatus.LOST, "500.00");
        awaitClose();
        steps.clear();

        tell(DisputeStatus.WON, "500.00");
        awaitClose();

        assertThat(steps).containsExactly("record LOST", "move WON");
        assertThat(output.getAll()).contains("went LOST → WON").contains("forfeited 500.00 INR");
    }

    /** A closed record and a contradicting status: nothing moves, a human is told (S-22.5). */
    @Test
    void aClosedRecordStopsAContradictingRun(CapturedOutput output) {
        tell(DisputeStatus.WON, "500.00");
        awaitClose();
        steps.clear();

        tell(DisputeStatus.OPEN, "500.00");
        awaitClose();

        assertThat(steps).containsExactly("record WON");
        assertThat(output.getAll()).contains("can't move there");
    }

    /** Our own record of the dispute breaking: nothing holds that, so it stops and says so. */
    @ParameterizedTest
    @ValueSource(strings = {"record", "topUp", "held", "move"})
    void aStepOfOurOwnBreakingAlertsAndStops(String step, CapturedOutput output) {
        disputes.broken = step;

        tell(DisputeStatus.LOST, "500.00");

        assertThatThrownBy(this::awaitClose).isInstanceOf(WorkflowFailedException.class);
        assertThat(output.getAll()).containsOnlyOnce("its workflow stopped at a step that broke");
    }

    private void tell(DisputeStatus status, String amount) {
        saga.tell(
                new DisputeNews(
                        DISPUTE,
                        "pi_test",
                        topUpId,
                        Money.parse(amount, Currency.INR),
                        "fraudulent",
                        OPENED.plus(Duration.ofDays(7)),
                        status,
                        OPENED));
    }

    private void awaitClose() {
        client.newUntypedWorkflowStub(DISPUTE).getResult(Void.class);
    }

    private WorkflowExecutionStatus status() {
        return client.newUntypedWorkflowStub(DISPUTE).describe().getStatus();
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

    /** The Dispute record, the Top-up and Stripe, in memory; one dispute. */
    static class FakeDisputes implements DisputeActivities {

        final List<String> steps;
        final Map<String, String> row = new ConcurrentHashMap<>();

        /** Each read takes the next; the last stays. FUNDED when none is given. */
        final Deque<TopUpState> topUpStates = new ArrayDeque<>();

        volatile int topUpReads;
        volatile @Nullable Reported fetchAnswer;

        /** The call that fails non-retryable, as a broken invariant would; null for none. */
        volatile @Nullable String broken;

        FakeDisputes(List<String> steps) {
            this.steps = steps;
        }

        private void breakIfTold(String call) {
            if (call.equals(broken)) {
                throw ApplicationFailure.newNonRetryableFailure(
                        call + " broke", DisputeActivitiesImpl.DISPUTE_CONFLICT);
            }
        }

        @Override
        public synchronized Stored record(News news) {
            breakIfTold("record");
            boolean isNew = !row.containsKey("status");
            if (isNew) {
                DisputeStatus first =
                        news.status() == DisputeStatus.LOST ? DisputeStatus.OPEN : news.status();
                row.put("status", first.name());
                row.put("amount", news.amount());
            }
            steps.add("record " + row.get("status"));
            return stored(isNew);
        }

        @Override
        public synchronized TopUpView topUp(UUID topUpId) {
            breakIfTold("topUp");
            topUpReads++;
            TopUpState state =
                    topUpStates.size() > 1
                            ? topUpStates.poll()
                            : topUpStates.isEmpty() ? TopUpState.FUNDED : topUpStates.peek();
            return new TopUpView(state, "500.00");
        }

        @Override
        public synchronized Stored held(String disputeId, String heldAmount, String currency) {
            breakIfTold("held");
            if (!row.containsKey("shortfall")) {
                BigDecimal disputed = new BigDecimal(row.getOrDefault("amount", "0"));
                row.put("held", heldAmount);
                row.put("shortfall", disputed.subtract(new BigDecimal(heldAmount)).toPlainString());
            }
            steps.add("held " + heldAmount);
            return stored(false);
        }

        @Override
        public synchronized Stored move(String disputeId, DisputeStatus target) {
            breakIfTold("move");
            DisputeStatus from = status();
            if (from != target && !from.canMoveTo(target)) {
                throw ApplicationFailure.newNonRetryableFailure(
                        from + " → " + target, DisputeActivitiesImpl.DISPUTE_CONFLICT);
            }
            row.put("status", target.name());
            steps.add("move " + target);
            return stored(false);
        }

        @Override
        public Reported fetch(String disputeId) {
            steps.add("fetch");
            Reported answer = fetchAnswer;
            return answer != null ? answer : new Reported(status(), status().name());
        }

        DisputeStatus status() {
            return DisputeStatus.valueOf(row.get("status"));
        }

        @Nullable String shortfall() {
            return row.get("shortfall");
        }

        private Stored stored(boolean isNew) {
            return new Stored(status(), row.get("shortfall"), isNew);
        }
    }

    /** wallet-service's dispute holds, in memory: holds {@code min(asked, Main Balance)}. */
    static class FakeHolds implements DisputeHoldActivities {

        final List<String> steps;
        final List<HoldForDisputeRequest> holdRequests = new CopyOnWriteArrayList<>();
        volatile Money mainBalance = Money.parse("10000.00", Currency.INR);
        volatile @Nullable String holdFailureType;
        volatile @Nullable String held;

        FakeHolds(List<String> steps) {
            this.steps = steps;
        }

        @Override
        public DisputeHoldResult holdForDispute(HoldForDisputeRequest request) {
            holdRequests.add(request);
            steps.add("hold " + request.amount());
            String failure = holdFailureType;
            if (failure != null) {
                throw ApplicationFailure.newNonRetryableFailure("Funding isn't Completed", failure);
            }
            Money asked = Money.parse(request.amount(), Currency.INR);
            Money taken = asked.compareTo(mainBalance) <= 0 ? asked : mainBalance;
            held = taken.toPlainString();
            return new DisputeHoldResult(taken.toPlainString(), "INR");
        }

        @Override
        public DisputeHoldResult releaseDisputeHold(DisputeHoldRequest request) {
            steps.add("release");
            return new DisputeHoldResult(String.valueOf(held), "INR");
        }

        @Override
        public DisputeHoldResult forfeitDisputeHold(DisputeHoldRequest request) {
            steps.add("forfeit");
            return new DisputeHoldResult(String.valueOf(held), "INR");
        }
    }
}
