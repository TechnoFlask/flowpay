package io.github.technoflask.flowpay.platform.retention;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;

/**
 * Runs a {@link RetentionPurge} on a fixed delay while the application runs. Its own single thread,
 * so a service needs no {@code @EnableScheduling}.
 *
 * <p>The first run comes {@value #STARTUP_DELAY_MINUTES} minute after start, not one interval
 * after: a service restarted more often than the interval would otherwise never purge. The delay
 * keeps the purge out of startup.
 */
@Slf4j
public class RetentionPurgeSchedule implements SmartLifecycle {

    static final long STARTUP_DELAY_MINUTES = 1;

    private final RetentionPurge purge;
    private final Duration interval;
    private final Duration startupDelay;

    /** Null while stopped. */
    private @Nullable ScheduledExecutorService executor;

    public RetentionPurgeSchedule(RetentionPurge purge, Duration interval) {
        this(purge, interval, Duration.ofMinutes(STARTUP_DELAY_MINUTES));
    }

    RetentionPurgeSchedule(RetentionPurge purge, Duration interval, Duration startupDelay) {
        this.purge = purge;
        this.interval = interval;
        // Never later than a regular run would be.
        this.startupDelay = startupDelay.compareTo(interval) < 0 ? startupDelay : interval;
    }

    @Override
    public synchronized void start() {
        ScheduledExecutorService started =
                Executors.newSingleThreadScheduledExecutor(
                        Thread.ofPlatform().name(purge.table() + "-purge").daemon().factory());
        started.scheduleWithFixedDelay(
                this::runOnce, startupDelay.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
        executor = started;
    }

    @Override
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return executor != null;
    }

    /** Never throws: an exception would cancel every later run. */
    private void runOnce() {
        try {
            int deleted = purge.purge();
            if (deleted > 0) {
                log.info("Purged {} {} rows past retention", deleted, purge.table());
            }
        } catch (RuntimeException e) {
            log.warn("{} purge failed; retrying in {}", purge.table(), interval, e);
        }
    }
}
