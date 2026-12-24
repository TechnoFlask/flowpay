package io.github.technoflask.flowpay.platform.events;

import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.BackOffExecution;

/**
 * Retries a failed event without limit while the database is down, and by the usual back-off
 * otherwise. Only failures with a healthy database count as attempts, so an outage of any length
 * dead-letters nothing, while an event that breaks its own connection every time still runs out.
 *
 * <p>Spring Kafka asks for the next interval once per failure, waits it out, then polls again. So
 * the consumer keeps polling through an outage, and Kafka doesn't take it for dead, as long as one
 * attempt, one probe and one {@code outageInterval} fit in {@code max.poll.interval.ms}.
 */
@RequiredArgsConstructor
final class OutageBackOff implements BackOff {

    private final DatabaseOutage outage;
    private final Duration outageInterval;
    private final BackOff usual;

    @Override
    public BackOffExecution start() {
        BackOffExecution attempts = usual.start();
        return () -> outage.isOngoing() ? outageInterval.toMillis() : attempts.nextBackOff();
    }
}
