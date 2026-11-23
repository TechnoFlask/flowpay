package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * The refund's compensation, with a human to turn to when it breaks (S-21.14). {@link
 * RefundCompensation} ends every outcome anyone planned for (refunded, failed, disputed, refused).
 * An activity failing any other way is a bug or a broken invariant, and retrying it on its own
 * would only repeat it; failing the workflow would forget a Customer whose card is charged. So it
 * holds:
 *
 * <ol>
 *   <li>REFUND_NEEDS_ATTENTION, and an alert. Best effort: if that move is what breaks, it still
 *       holds and the alert says so, since the workflow is what knows;
 *   <li>wait for an operator, alerting again every {@link #REMINDER}, with no limit;
 *   <li>a retry moves it back to REFUNDING and runs the refund again: safe, since the refund is
 *       idempotent on the Top-up id and adopts one Stripe made already (S-21.4). Breaking again
 *       holds again, with a fresh alert;
 *   <li>a manual settlement moves it to REFUNDED_MANUALLY: the Customer was paid outside Stripe.
 * </ol>
 *
 * <p>Only an {@link ActivityFailure} holds: it is in the workflow's history, so no deploy changes
 * it. A plain exception from our own workflow code is left to fail the workflow task, which a fix
 * resumes.
 *
 * <p>The operator's decision arrives as an Update ({@link #decide}), which returns once the
 * workflow has moved the row, so the endpoint can answer with the new state.
 */
@RequiredArgsConstructor
final class RefundAttention {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(RefundAttention.class);

    /** How often a held refund alerts again while nobody acts on it. */
    static final Duration REMINDER = Duration.ofHours(24);

    /** What an operator may decide for a held refund. */
    enum Choice {
        RETRY,
        SETTLE_MANUALLY
    }

    private final RefundCompensation refund;
    private final TopUpActivities topUps;

    /** Waiting for an operator. */
    private boolean holding;

    /** The operator's decision, taken by an Update; null until there is one. */
    private @Nullable Decision decided;

    /** Refunds the charge, holding for an operator each time the refund breaks. */
    void compensate(UUID topUpId, String paymentIntentId, String walletDeclineReason) {
        ActivityFailure broken =
                attempt(() -> refund.compensate(topUpId, paymentIntentId, walletDeclineReason));
        while (broken != null) {
            Decision taken = holdForOps(topUpId, walletDeclineReason, broken);
            broken =
                    switch (taken.choice) {
                        case RETRY -> {
                            ActivityFailure reopened =
                                    attempt(() -> topUps.refunding(topUpId, walletDeclineReason));
                            taken.done = true;
                            yield reopened != null
                                    ? reopened
                                    : attempt(() -> refund.refund(topUpId, paymentIntentId));
                        }
                        case SETTLE_MANUALLY -> {
                            ActivityFailure settled =
                                    attempt(() -> topUps.refundedManually(topUpId));
                            taken.done = true;
                            if (settled == null) {
                                log.info(
                                        "Top-up {} was paid back outside Stripe:"
                                                + " REFUNDED_MANUALLY",
                                        topUpId);
                            }
                            yield settled;
                        }
                    };
        }
    }

    /** Whether an operator's decision would be taken now: what the Updates' validators check. */
    boolean isAwaitingOps() {
        return holding && decided == null;
    }

    /**
     * An operator's decision, from an Update handler: returns once the workflow has acted on it.
     *
     * @throws IllegalStateException if the refund isn't held; the validator rejects that first
     */
    void decide(Choice choice) {
        if (!isAwaitingOps()) {
            throw new IllegalStateException("The refund isn't waiting for an operator");
        }
        Decision decision = new Decision(choice);
        decided = decision;
        Workflow.await(() -> decision.done);
    }

    private Decision holdForOps(UUID topUpId, String reason, ActivityFailure broken) {
        holding = true;
        ActivityFailure unmarked = attempt(() -> topUps.needsAttention(topUpId, reason));
        log.error(
                Alerts.ALERT,
                "Top-up {}: its refund broke ({}){}. The card is charged and the Customer is"
                        + " owed: fix the cause, then POST /v1/ops/top-ups/{}/refund-retry, or pay"
                        + " them by hand and POST /v1/ops/top-ups/{}/manual-settlement",
                topUpId,
                describe(broken),
                unmarked == null
                        ? "; REFUND_NEEDS_ATTENTION"
                        : ", and so did marking it REFUND_NEEDS_ATTENTION ("
                                + describe(unmarked)
                                + "); the row is behind, the workflow is holding it",
                topUpId,
                topUpId);
        int reminders = 0;
        while (!Workflow.await(REMINDER, () -> decided != null)) {
            reminders++;
            log.error(
                    Alerts.ALERT,
                    "Top-up {}: its refund has waited {} hours for an operator ({}); still"
                            + " REFUND_NEEDS_ATTENTION",
                    topUpId,
                    REMINDER.multipliedBy(reminders).toHours(),
                    describe(broken));
        }
        holding = false;
        Decision taken = decided;
        decided = null;
        return Objects.requireNonNull(taken);
    }

    /** Runs one step; the failure if an activity in it broke, else null. */
    private static @Nullable ActivityFailure attempt(Runnable step) {
        try {
            step.run();
            return null;
        } catch (ActivityFailure e) {
            return e;
        }
    }

    private static String describe(ActivityFailure failure) {
        String what =
                failure.getCause() instanceof ApplicationFailure cause
                        ? cause.getType() + ": " + cause.getOriginalMessage()
                        : String.valueOf(failure.getCause());
        return failure.getActivityType() + ", " + what;
    }

    /** One decision; {@code done} once the workflow has moved the row for it. */
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    private static final class Decision {

        private final Choice choice;
        private boolean done;
    }
}
