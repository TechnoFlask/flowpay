package io.github.technoflask.flowpay.payment.topup.workflow;

import java.time.Duration;

/**
 * The schedule for asking Stripe again while its answer is still pending: a processing payment or a
 * pending refund. First check after a minute, doubling, at most an hour apart. A human is told
 * after the {@value #CHECKS_BEFORE_ALERT}th check (about five hours in), then once a day, and
 * checking goes on.
 *
 * <p>One instance per wait. Pure arithmetic, so it is safe in workflow code.
 */
final class StatusPolling {

    static final Duration FIRST_CHECK = Duration.ofMinutes(1);
    static final Duration MAX_INTERVAL = Duration.ofHours(1);
    static final int CHECKS_BEFORE_ALERT = 10;

    /** How often anything a Top-up is stuck on alerts again while nobody acts on it. */
    static final Duration REMINDER = Duration.ofHours(24);

    /** By the first alert the checks are {@link #MAX_INTERVAL} apart, so this many are a day. */
    static final int CHECKS_BETWEEN_ALERTS = (int) REMINDER.dividedBy(MAX_INTERVAL);

    private Duration wait = FIRST_CHECK;
    private int checks;

    /** How long to wait before the next check. */
    Duration nextWait() {
        return wait;
    }

    /**
     * Records a check and lengthens the next wait.
     *
     * @return true if a human should be told, should the answer still be pending: on the first
     *     alert's check, then once a day
     */
    boolean checked() {
        checks++;
        Duration doubled = wait.multipliedBy(2);
        wait = doubled.compareTo(MAX_INTERVAL) <= 0 ? doubled : MAX_INTERVAL;
        return checks >= CHECKS_BEFORE_ALERT
                && (checks - CHECKS_BEFORE_ALERT) % CHECKS_BETWEEN_ALERTS == 0;
    }

    int checks() {
        return checks;
    }
}
