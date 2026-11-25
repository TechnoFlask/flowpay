package io.github.technoflask.flowpay.payment.topup.workflow;

import java.time.Duration;

/**
 * The schedule for asking Stripe again while its answer is still pending: a processing payment
 * (S-20.4) or a pending refund (S-21.7). First check after a minute, doubling, at most an hour
 * apart; a human is told after the {@value #CHECKS_BEFORE_ALERT}th check, and checking goes on.
 *
 * <p>One instance per wait. Pure arithmetic, so it is safe in workflow code.
 */
final class StatusPolling {

    static final Duration FIRST_CHECK = Duration.ofMinutes(1);
    static final Duration MAX_INTERVAL = Duration.ofHours(1);
    static final int CHECKS_BEFORE_ALERT = 10;

    private Duration wait = FIRST_CHECK;
    private int checks;

    /** How long to wait before the next check. */
    Duration nextWait() {
        return wait;
    }

    /**
     * Records a check and lengthens the next wait.
     *
     * @return true exactly once: on the check after which a human should be told, if the answer is
     *     still pending
     */
    boolean checked() {
        checks++;
        Duration doubled = wait.multipliedBy(2);
        wait = doubled.compareTo(MAX_INTERVAL) <= 0 ? doubled : MAX_INTERVAL;
        return checks == CHECKS_BEFORE_ALERT;
    }

    int checks() {
        return checks;
    }
}
