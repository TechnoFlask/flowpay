package io.github.technoflask.flowpay.payment.dispute.workflow;

import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.HoldForDisputeRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeProvider.Reported;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeActivities.Stored;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeActivities.TopUpView;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.workflow.ActivityStubs;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * One Stripe dispute, from the first webhook to its outcome (S-16.15, S-22).
 *
 * <ol>
 *   <li><b>Record it</b>, OPEN if first seen LOST, and alert. A run that finds the record already
 *       closed acts only on a late win (S-22.5) and ends (S-22.4). One first seen WON or DROPPED
 *       moves no money, but still waits for the Top-up, to tell a human what it means for it.
 *   <li><b>Wait for the Top-up to settle</b> (S-22.2): poll its state, backing off, until it is
 *       final or REFUNDED. AWAITING_PAYMENT is waited on too: Stripe only disputes a charge that
 *       succeeded, so the Top-up is behind, not unpaid.
 *   <li><b>Follow the dispute</b> (S-22.7): apply the most decided status heard so far, then wait
 *       for a webhook, or fetch it from Stripe when none comes, backing off to a day.
 * </ol>
 *
 * <p>Applying a status runs whatever it needs that hasn't run (S-22.4): OPEN holds; WON releases;
 * LOST holds then forfeits (closed/lost seen first), INQUIRY and DROPPED move no money. The hold
 * only happens for a FUNDED Top-up (S-22.1), for {@code min(disputed, Top-up amount)}, which
 * wallet-service caps at the Main Balance (S-22.3). WON and LOST are written after their money
 * moved, so a closed record means the money is settled (S-22.4 amended).
 *
 * <p>A money step wallet-service refuses for good waits for an operator ({@link
 * MoneyStepAttention}).
 */
@WorkflowImpl(taskQueues = DisputeWorkflow.TASK_QUEUE)
public class DisputeWorkflowImpl implements DisputeWorkflow {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(DisputeWorkflowImpl.class);

    /** Polling the Top-up: a minute, doubling, at most an hour apart (S-22.2). */
    static final Duration FIRST_TOP_UP_CHECK = Duration.ofMinutes(1);

    static final Duration MAX_TOP_UP_CHECK = Duration.ofHours(1);

    /** A human is told after this many checks of a Top-up that hasn't settled. */
    static final int TOP_UP_CHECKS_BEFORE_ALERT = 10;

    /** Fetching the dispute when no webhook comes: an hour, doubling, at most a day (S-22.7). */
    static final Duration FIRST_FETCH = Duration.ofHours(1);

    static final Duration MAX_FETCH = Duration.ofDays(1);

    private final DisputeActivities disputes =
            ActivityStubs.of(DisputeActivities.class, TASK_QUEUE);
    private final DisputeHoldActivities wallet =
            ActivityStubs.of(DisputeHoldActivities.class, WalletActivities.TASK_QUEUE);
    private final MoneyStepAttention attention = new MoneyStepAttention();

    /** The first news: the dispute's facts (amount, reason, Top-up). */
    private @Nullable News facts;

    /** The most decided status heard so far, by webhook or fetch. */
    private @Nullable DisputeStatus reported;

    /** A webhook came since the workflow last applied the news. */
    private boolean heard;

    /** An operator skipped a money step: settled by hand. */
    private boolean skipped;

    @Override
    public void run(Input input) {
        Workflow.await(() -> facts != null);
        News news = Objects.requireNonNull(facts);
        try {
            follow(news);
        } catch (ActivityFailure e) {
            DisputeAlerts.stopped(news, e);
            throw e;
        }
    }

    private void follow(News news) {
        Stored stored = disputes.record(news);
        if (stored.isNew()) {
            DisputeAlerts.opened(news);
        }
        if (stored.status().isClosed() && !stored.isNew()) {
            revisit(news, stored);
            end();
            return;
        }

        TopUpView topUp = awaitSettled(news);
        DisputeAlerts.settled(news, topUp.state());
        if (stored.status().isClosed()) {
            // First seen WON or DROPPED: nothing was held, so no money moves (S-22.4), but a
            // Top-up whose money never reached the Main Balance still needs a human.
            if (stored.status() == DisputeStatus.WON) {
                DisputeAlerts.closed(news, topUp.state(), DisputeStatus.WON, stored, false);
            }
            end();
            return;
        }

        Backoff fetches = new Backoff(FIRST_FETCH, MAX_FETCH);
        while (true) {
            heard = false;
            stored = apply(Objects.requireNonNull(reported), news, stored, topUp);
            if (stored.status().isClosed()) {
                break;
            }
            if (!Workflow.await(fetches.next(), () -> heard)) {
                fetch(news);
            }
        }
        end();
    }

    @Override
    public void changed(News news) {
        if (facts == null) {
            facts = news;
        }
        offer(news.status());
        heard = true;
    }

    @Override
    public void retryMoneyStep() {
        attention.decide(MoneyStepAttention.Choice.RETRY);
    }

    @Override
    public void validateRetryMoneyStep() {
        requireHeldStep();
    }

    @Override
    public void skipMoneyStep() {
        attention.decide(MoneyStepAttention.Choice.SKIP);
    }

    @Override
    public void validateSkipMoneyStep() {
        requireHeldStep();
    }

    /**
     * A fresh run on a closed record: a late webhook, or a late win (S-22.4, S-22.5). Only LOST →
     * WON acts, and only by alerting; any other different status is a contradiction.
     */
    private void revisit(News news, Stored stored) {
        DisputeStatus latest = Objects.requireNonNull(reported);
        if (latest == stored.status()) {
            return;
        }
        if (stored.status() == DisputeStatus.LOST && latest == DisputeStatus.WON) {
            DisputeAlerts.lateWin(news, disputes.move(news.disputeId(), DisputeStatus.WON));
            return;
        }
        DisputeAlerts.contradicts(news, stored.status(), latest);
    }

    /** Polls the Top-up until its money has stopped moving (S-22.2, S-22.1 amended). */
    private TopUpView awaitSettled(News news) {
        Backoff checks = new Backoff(FIRST_TOP_UP_CHECK, MAX_TOP_UP_CHECK);
        int checked = 0;
        while (true) {
            TopUpView topUp = disputes.topUp(news.topUpId());
            if (isSettled(topUp.state())) {
                return topUp;
            }
            checked++;
            if (checked == TOP_UP_CHECKS_BEFORE_ALERT) {
                DisputeAlerts.waitingForTopUp(news, topUp.state(), checked);
            }
            Workflow.sleep(checks.next());
        }
    }

    /**
     * Runs what {@code target} needs that hasn't run, then records it.
     *
     * @return the record as it is afterwards
     */
    private Stored apply(DisputeStatus target, News news, Stored stored, TopUpView topUp) {
        String id = news.disputeId();
        if (target == stored.status()) {
            return target == DisputeStatus.OPEN ? hold(news, stored, topUp) : stored;
        }
        if (stored.status() == DisputeStatus.INQUIRY
                && (target == DisputeStatus.WON || target == DisputeStatus.LOST)) {
            // The escalation came by an event we don't subscribe to; the fetch missed it too.
            stored = disputes.move(id, DisputeStatus.OPEN);
        }
        if (!stored.status().canMoveTo(target)) {
            DisputeAlerts.contradicts(news, stored.status(), target);
            return stored;
        }
        return switch (target) {
            case OPEN -> hold(news, disputes.move(id, DisputeStatus.OPEN), topUp);
            case WON -> close(news, settle(news, stored, StepKind.RELEASE), topUp, target);
            case LOST ->
                    close(
                            news,
                            settle(news, hold(news, stored, topUp), StepKind.FORFEIT),
                            topUp,
                            target);
            case DROPPED -> {
                log.info("Dispute {}: the inquiry ended with no chargeback", id);
                yield disputes.move(id, DisputeStatus.DROPPED);
            }
            // Nothing moves to INQUIRY: canMoveTo refused it above.
            case INQUIRY -> stored;
        };
    }

    /**
     * Holds the disputed money if this Top-up's money reached the Main Balance and nothing is held
     * yet (S-22.1, S-22.3 amended).
     */
    private Stored hold(News news, Stored stored, TopUpView topUp) {
        if (topUp.state() != TopUpState.FUNDED || stored.holdRan() || skipped) {
            return stored;
        }
        Currency currency = Currency.valueOf(news.currency());
        Money disputed = Money.parse(news.amount(), currency);
        Money charged = Money.parse(topUp.amount(), currency);
        Money asked = disputed.compareTo(charged) <= 0 ? disputed : charged;
        DisputeHoldResult held =
                attention.run(
                        news.disputeId(),
                        "HoldForDispute",
                        () ->
                                wallet.holdForDispute(
                                        new HoldForDisputeRequest(
                                                news.disputeId(),
                                                news.topUpId(),
                                                asked.toPlainString(),
                                                currency.name())));
        if (held == null) {
            skipped = true;
            return stored;
        }
        Stored recorded = disputes.held(news.disputeId(), held.heldAmount(), held.currency());
        log.info(
                "Dispute {}: held {} {}, shortfall {}",
                news.disputeId(),
                held.heldAmount(),
                held.currency(),
                recorded.shortfall());
        return recorded;
    }

    /** Releases or forfeits the hold, if one ran. */
    private Stored settle(News news, Stored stored, StepKind kind) {
        if (!stored.holdRan()) {
            return stored;
        }
        DisputeHoldRequest request = new DisputeHoldRequest(news.disputeId());
        DisputeHoldResult moved =
                attention.run(
                        news.disputeId(),
                        kind.activity,
                        () ->
                                kind == StepKind.RELEASE
                                        ? wallet.releaseDisputeHold(request)
                                        : wallet.forfeitDisputeHold(request));
        if (moved == null) {
            skipped = true;
        }
        return stored;
    }

    /** Writes WON or LOST, last (S-22.4 amended), and tells a human what it means. */
    private Stored close(News news, Stored stored, TopUpView topUp, DisputeStatus outcome) {
        Stored closed = disputes.move(news.disputeId(), outcome);
        DisputeAlerts.closed(news, topUp.state(), outcome, closed, skipped);
        return closed;
    }

    /** The safety net for a webhook that never came (S-22.7). */
    private void fetch(News news) {
        Reported now;
        try {
            now = disputes.fetch(news.disputeId());
        } catch (ActivityFailure e) {
            // Retries are unlimited, so only Stripe's refusal gets here. The fetch is only the
            // safety net: alert, and ask again next time.
            DisputeAlerts.fetchRefused(
                    news,
                    e.getCause() instanceof ApplicationFailure failure
                            ? failure.getOriginalMessage()
                            : String.valueOf(e.getCause()));
            return;
        }
        DisputeStatus status = now.status();
        if (status == null) {
            DisputeAlerts.unknownStatus(news, now.statusAsSent());
            return;
        }
        offer(status);
    }

    /** Keeps the most decided status heard: closed beats open, whatever order they came in. */
    private void offer(DisputeStatus status) {
        if (reported == null || progress(status) >= progress(reported)) {
            reported = status;
        }
    }

    /** How far a status is along the dispute's story; a late win is the furthest. */
    private static int progress(DisputeStatus status) {
        return switch (status) {
            case INQUIRY -> 0;
            case OPEN -> 1;
            case LOST, DROPPED -> 2;
            case WON -> 3;
        };
    }

    /**
     * The Top-up's money has stopped moving: final, REFUNDED, which can still fail but never
     * reaches the Main Balance either way, or REFUND_FAILED, which only an operator moves on, and
     * who must hear now not to pay by hand while the dispute is open.
     */
    private static boolean isSettled(TopUpState state) {
        return state.isFinal() || state == TopUpState.REFUNDED || state == TopUpState.REFUND_FAILED;
    }

    private void requireHeldStep() {
        if (!attention.isAwaitingOps()) {
            throw new IllegalStateException(MoneyStepAttention.NOT_HOLDING);
        }
    }

    /** Lets an operator's Update still in flight answer before the workflow closes. */
    private void end() {
        Workflow.await(Workflow::isEveryHandlerFinished);
    }

    /** The money step that ends a hold. */
    @RequiredArgsConstructor
    private enum StepKind {
        RELEASE("ReleaseDisputeHold"),
        FORFEIT("ForfeitDisputeHold");

        private final String activity;
    }
}
