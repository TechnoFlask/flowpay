package io.github.technoflask.flowpay.platform.retention;

import io.github.technoflask.flowpay.platform.schedule.FixedDelaySchedule;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;

/**
 * Runs a {@link RetentionPurge} on a fixed delay while the application runs, logging what each run
 * deleted. The scheduling itself is {@link FixedDelaySchedule}'s.
 */
@Slf4j
public class RetentionPurgeSchedule extends FixedDelaySchedule {

    public RetentionPurgeSchedule(RetentionPurge purge, Duration interval) {
        super(purge.table() + "-purge", () -> purgeOnce(purge), interval);
    }

    RetentionPurgeSchedule(RetentionPurge purge, Duration interval, Duration startupDelay) {
        super(purge.table() + "-purge", () -> purgeOnce(purge), interval, startupDelay);
    }

    private static void purgeOnce(RetentionPurge purge) {
        int deleted = purge.purge();
        if (deleted > 0) {
            log.info("Purged {} {} rows past retention", deleted, purge.table());
        }
    }
}
