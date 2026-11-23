package io.github.technoflask.flowpay.payment.dispute.workflow;

import java.time.Duration;

/**
 * A wait that doubles each time, up to a cap. One instance per wait; pure arithmetic, so it is safe
 * in workflow code.
 */
final class Backoff {

    private final Duration max;
    private Duration wait;

    Backoff(Duration first, Duration max) {
        this.wait = first;
        this.max = max;
    }

    /** How long to wait now; the wait after it is twice as long, up to the cap. */
    Duration next() {
        Duration now = wait;
        Duration doubled = wait.multipliedBy(2);
        wait = doubled.compareTo(max) <= 0 ? doubled : max;
        return now;
    }
}
