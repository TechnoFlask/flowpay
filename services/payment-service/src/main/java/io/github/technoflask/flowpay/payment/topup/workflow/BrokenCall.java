package io.github.technoflask.flowpay.payment.topup.workflow;

import io.temporal.workflow.Workflow;
import java.time.Duration;

/**
 * A call that failed outright and is made again until it is answered: when to try next, and when to
 * tell a human. For a call the workflow can't close without: {@link FundingRelease}'s cancel, and
 * {@link PaymentSettlement}'s questions to Stripe.
 *
 * <p>Tries again on {@link StatusPolling}'s schedule (a minute, doubling, then hourly), alerting on
 * the first failure and then every {@link StatusPolling#REMINDER}, with no limit. Each try is a new
 * activity, so once the cause is fixed the next one works and the workflow moves on by itself: no
 * deploy, no reset.
 *
 * <p>One instance per run of failures; only from workflow code, whose clock it reads.
 */
final class BrokenCall {

    private final StatusPolling backoff = new StatusPolling();

    private Duration wait = Duration.ZERO;
    private long failingSince;
    private long lastAlert;

    /**
     * Records a failure and lengthens the next wait.
     *
     * @return true if a human should be told now: the first failure, then one per reminder
     */
    boolean failed() {
        long now = Workflow.currentTimeMillis();
        boolean first = backoff.checks() == 0;
        if (first) {
            failingSince = now;
        }
        boolean alertDue = first || now - lastAlert >= StatusPolling.REMINDER.toMillis();
        if (alertDue) {
            lastAlert = now;
        }
        wait = backoff.nextWait();
        backoff.checked();
        return alertDue;
    }

    /** How long to wait before calling again, after a failure. */
    Duration nextWait() {
        return wait;
    }

    int failures() {
        return backoff.checks();
    }

    /** How long it has been failing, for an alert's text; empty on the first failure. */
    String failingFor() {
        long hours = Duration.ofMillis(Workflow.currentTimeMillis() - failingSince).toHours();
        return hours == 0 ? "" : ", still failing after " + hours + " hours";
    }
}
