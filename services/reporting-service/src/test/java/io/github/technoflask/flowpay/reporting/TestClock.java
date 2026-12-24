package io.github.technoflask.flowpay.reporting;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * A Clock a test can stop at an instant, replacing the service's UTC clock in every {@link
 * ServiceTest}. Running, it is the real time.
 */
public final class TestClock extends Clock {

    private volatile @Nullable Instant stoppedAt;

    /** Stops the clock at {@code instant} until {@link #run}. */
    public void stopAt(Instant instant) {
        stoppedAt = instant;
    }

    /** Back to the real time. */
    public void run() {
        stoppedAt = null;
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        Instant stopped = stoppedAt;
        return stopped == null ? Instant.now() : stopped;
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        @Primary
        TestClock testClock() {
            return new TestClock();
        }
    }
}
