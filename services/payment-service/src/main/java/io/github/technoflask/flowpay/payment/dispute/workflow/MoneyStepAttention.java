package io.github.technoflask.flowpay.payment.dispute.workflow;

import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * A money step wallet-service refuses for good, with a human to turn to. The hold, the release and
 * the forfeit are retried by Temporal until they pass; one that comes back non-retryable means
 * payment-service and wallet-service disagree about the money (the Funding isn't Completed, no hold
 * row, a hold already resolved the other way). A consistency bug: retrying on its own repeats it,
 * and guessing could move money the dispute never touched. So it holds, like a broken refund
 * (S-21.14):
 *
 * <ol>
 *   <li>an alert, and a wait for an operator, alerting again every {@link #REMINDER};
 *   <li>a retry, once the data is fixed, runs the step again (each step is idempotent on the
 *       dispute id); breaking again holds again;
 *   <li>a skip means a human has settled the money by hand: the step is left out and the dispute
 *       carries on.
 * </ol>
 *
 * <p>The decision arrives as an Update ({@link #decide}), which returns once the workflow has taken
 * it.
 */
final class MoneyStepAttention {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(MoneyStepAttention.class);

    /** How often a held step alerts again while nobody acts on it. */
    static final Duration REMINDER = Duration.ofHours(24);

    /** What an operator may decide for a held step. */
    enum Choice {
        RETRY,
        SKIP
    }

    /** Waiting for an operator. */
    private boolean holding;

    /** The operator's decision, taken by an Update; null until there is one. */
    private @Nullable Decision decided;

    /**
     * Runs {@code step}, holding for an operator each time it breaks.
     *
     * @return its result, or null if an operator skipped it
     */
    <T> @Nullable T run(String disputeId, String step, Supplier<T> call) {
        while (true) {
            try {
                return call.get();
            } catch (ActivityFailure broken) {
                if (holdForOps(disputeId, step, broken) == Choice.SKIP) {
                    log.info("Dispute {}: {} skipped by an operator", disputeId, step);
                    return null;
                }
            }
        }
    }

    /** Whether an operator's decision would be taken now: what the Updates' validators check. */
    boolean isAwaitingOps() {
        return holding && decided == null;
    }

    /**
     * An operator's decision, from an Update handler: returns once the workflow has taken it.
     *
     * @throws IllegalStateException if no step is held; the validator rejects that first
     */
    void decide(Choice choice) {
        if (!isAwaitingOps()) {
            throw new IllegalStateException(NOT_HOLDING);
        }
        Decision decision = new Decision(choice);
        decided = decision;
        Workflow.await(() -> decision.taken);
    }

    /** Why an operator's Update was rejected. */
    static final String NOT_HOLDING = "No money step of this dispute is waiting for an operator";

    private Choice holdForOps(String disputeId, String step, ActivityFailure broken) {
        holding = true;
        log.error(
                Alerts.ALERT,
                "Dispute {}: wallet-service refused {} ({}). payment-service and wallet-service"
                        + " disagree about this money: fix the data, then POST"
                        + " /v1/ops/disputes/{}/money-step-retry, or settle it by hand and POST"
                        + " /v1/ops/disputes/{}/money-step-skip",
                disputeId,
                step,
                describe(broken),
                disputeId,
                disputeId);
        int reminders = 0;
        while (!Workflow.await(REMINDER, () -> decided != null)) {
            reminders++;
            log.error(
                    Alerts.ALERT,
                    "Dispute {}: {} has waited {} hours for an operator ({})",
                    disputeId,
                    step,
                    REMINDER.multipliedBy(reminders).toHours(),
                    describe(broken));
        }
        holding = false;
        Decision taken = Objects.requireNonNull(decided);
        decided = null;
        taken.taken = true;
        return taken.choice;
    }

    private static String describe(ActivityFailure failure) {
        return failure.getCause() instanceof ApplicationFailure cause
                ? cause.getType() + ": " + cause.getOriginalMessage()
                : String.valueOf(failure.getCause());
    }

    /** One decision; {@code taken} once the workflow has acted on it. */
    @RequiredArgsConstructor(access = AccessLevel.PRIVATE)
    private static final class Decision {

        private final Choice choice;
        private boolean taken;
    }
}
