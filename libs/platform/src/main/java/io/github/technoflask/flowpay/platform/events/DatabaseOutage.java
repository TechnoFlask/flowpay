package io.github.technoflask.flowpay.platform.events;

import io.github.technoflask.flowpay.platform.Alerts;
import io.github.technoflask.flowpay.platform.constraints.DatabaseErrors;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;

/**
 * Whether the service's database is down, asked of the database itself: a failed event can't say
 * whether the event or the database is at fault, a query that has nothing to do with the event can.
 *
 * <p>An outage alerts when it is noticed, then once per {@link #REMINDER} while it lasts, however
 * many events and listeners run into it. Its state is in memory: a restart may repeat an alert
 * early, never lose one.
 */
@Slf4j
@RequiredArgsConstructor
class DatabaseOutage {

    static final Duration REMINDER = Duration.ofHours(24);

    private static final int PROBE_TIMEOUT_SECONDS = 5;

    private final DSLContext dsl;
    private final Clock clock;

    private volatile @Nullable Ongoing ongoing;

    private record Ongoing(Instant since, Instant alertedAt) {}

    /** Asks the database, and alerts if it doesn't answer. Call it outside any transaction. */
    boolean isOngoing() {
        try {
            dsl.selectOne().queryTimeout(PROBE_TIMEOUT_SECONDS).execute();
        } catch (RuntimeException e) {
            noAnswer(e);
            return true;
        }
        answered();
        return false;
    }

    /** The database did some work, so an outage is over. Cheap when there is none. */
    void answered() {
        if (ongoing != null) {
            recovered();
        }
    }

    private synchronized void noAnswer(RuntimeException failure) {
        Instant now = clock.instant();
        Ongoing known = ongoing;
        if (known != null && now.isBefore(known.alertedAt().plus(REMINDER))) {
            return;
        }
        Instant since = known == null ? now : known.since();
        ongoing = new Ongoing(since, now);
        log.error(
                Alerts.ALERT,
                "The database has not answered since {}: {}. Events wait on their topics and are"
                        + " handled once it is back; Kafka keeps them only for the topics'"
                        + " retention",
                since,
                DatabaseErrors.summary(failure));
    }

    private synchronized void recovered() {
        Ongoing over = ongoing;
        if (over == null) {
            return;
        }
        ongoing = null;
        log.info(
                "The database answers again, after {}; events are handled again",
                Duration.between(over.since(), clock.instant()));
    }
}
