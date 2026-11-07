package io.github.technoflask.flowpay.platform.outbox;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;

/**
 * Runs {@link OutboxPurge} on a fixed delay while the application runs. Its own single thread, so a
 * service needs no {@code @EnableScheduling}.
 */
class OutboxPurgeSchedule implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(OutboxPurgeSchedule.class);

    private final OutboxPurge purge;
    private final Duration interval;
    private ScheduledExecutorService executor;

    OutboxPurgeSchedule(OutboxPurge purge, Duration interval) {
        this.purge = purge;
        this.interval = interval;
    }

    @Override
    public synchronized void start() {
        executor =
                Executors.newSingleThreadScheduledExecutor(
                        Thread.ofPlatform().name("outbox-purge").daemon().factory());
        executor.scheduleWithFixedDelay(
                this::runOnce, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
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
                log.info("Purged {} outbox rows past retention", deleted);
            }
        } catch (RuntimeException e) {
            log.warn("Outbox purge failed; retrying in {}", interval, e);
        }
    }
}
