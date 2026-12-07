package io.github.technoflask.flowpay.platform.schedule;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.SmartLifecycle;

/**
 * Runs a background task on a fixed delay while the application runs. Its own single thread, so a
 * service needs no {@code @EnableScheduling}, and one slow run never overlaps the next.
 *
 * <p>The first run comes {@value #STARTUP_DELAY_MINUTES} minute after start, not one interval
 * after: a service restarted more often than the interval would otherwise never run it. The delay
 * keeps the task out of startup.
 *
 * <p>Every replica runs its own schedule. A task is therefore safe to run twice at once: an
 * idempotent statement, never a counter.
 */
@Slf4j
public class FixedDelaySchedule implements SmartLifecycle {

    static final long STARTUP_DELAY_MINUTES = 1;

    private final String name;
    private final Runnable task;
    private final Duration interval;
    private final Duration startupDelay;

    /** Null while stopped. */
    private @Nullable ScheduledExecutorService executor;

    /**
     * @param name names the thread and the log lines, such as {@code outbox-purge}
     * @param task one run; an exception is logged and the next run still comes
     */
    public FixedDelaySchedule(String name, Runnable task, Duration interval) {
        this(name, task, interval, Duration.ofMinutes(STARTUP_DELAY_MINUTES));
    }

    protected FixedDelaySchedule(
            String name, Runnable task, Duration interval, Duration startupDelay) {
        this.name = name;
        this.task = task;
        this.interval = interval;
        // Never later than a regular run would be.
        this.startupDelay = startupDelay.compareTo(interval) < 0 ? startupDelay : interval;
    }

    @Override
    public synchronized void start() {
        ScheduledExecutorService started =
                Executors.newSingleThreadScheduledExecutor(
                        Thread.ofPlatform().name(name).daemon().factory());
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
            task.run();
        } catch (RuntimeException e) {
            log.warn("{} failed; retrying in {}", name, interval, e);
        }
    }
}
