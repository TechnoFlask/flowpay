package io.github.technoflask.flowpay.platform.retention;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class RetentionPurgeScheduleTest {

    /** Counts runs instead of touching a database; the first run fails, as a purge can. */
    private static final class CountingPurge extends RetentionPurge {

        final AtomicInteger runs = new AtomicInteger();

        CountingPurge() {
            super(null, Clock.systemUTC(), "test", "created_at", Duration.ofDays(1));
        }

        @Override
        public int purge() {
            if (runs.incrementAndGet() == 1) {
                throw new IllegalStateException("database unavailable");
            }
            return 0;
        }
    }

    @Test
    void firstRunComesAfterTheStartupDelayNotAWholeInterval() {
        CountingPurge purge = new CountingPurge();
        RetentionPurgeSchedule schedule =
                new RetentionPurgeSchedule(purge, Duration.ofHours(5), Duration.ofMillis(50));

        schedule.start();
        try {
            await().atMost(Duration.ofSeconds(30)).until(() -> purge.runs.get() == 1);
        } finally {
            schedule.stop();
        }
        assertThat(schedule.isRunning()).isFalse();
    }

    @Test
    void keepsRunningAfterAFailedRun() {
        CountingPurge purge = new CountingPurge();
        RetentionPurgeSchedule schedule =
                new RetentionPurgeSchedule(purge, Duration.ofMillis(50), Duration.ofMinutes(1));

        schedule.start();
        try {
            // The startup delay is capped at the interval, and the failure cancels nothing.
            await().atMost(Duration.ofSeconds(30)).until(() -> purge.runs.get() >= 3);
        } finally {
            schedule.stop();
        }
    }
}
