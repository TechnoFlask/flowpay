package io.github.technoflask.flowpay.platform.outbox;

import io.github.technoflask.flowpay.platform.Alerts;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jooq.DSLContext;

/**
 * Alerts when the service's events stop leaving its outbox, as seen from its Debezium replication
 * slot. Nobody else says so: once Postgres has dropped the WAL a slot needs, Debezium retries
 * forever and still reports RUNNING.
 *
 * <p>Falling behind is the early warning, while the connector only has to be started again. Lost
 * needs a repair ({@code infra/README.md}). Each alerts when it is noticed, then once per {@link
 * #REMINDER} while it lasts. The state is in memory: a restart may repeat an alert early, never
 * lose one.
 */
@RequiredArgsConstructor
@Slf4j
class ReplicationSlotAlerts implements Runnable {

    /** A quarter of the WAL Postgres keeps for a slot ({@code max_slot_wal_keep_size}, 4 GB). */
    static final long BEHIND_BYTES = 1024L * 1024 * 1024;

    static final Duration REMINDER = Duration.ofHours(24);

    private final DSLContext dsl;
    private final Clock clock;
    private final String slotName;
    private final long behindBytes;

    private State known = State.KEEPING_UP;
    private Instant alertedAt = Instant.MIN;

    private enum State {
        KEEPING_UP,
        BEHIND,
        LOST
    }

    @Override
    public void run() {
        State state = state();
        if (state == State.KEEPING_UP) {
            if (known != State.KEEPING_UP) {
                log.info("Replication slot {} is keeping up again", slotName);
            }
            known = state;
            return;
        }
        Instant now = clock.instant();
        if (state == known && now.isBefore(alertedAt.plus(REMINDER))) {
            return;
        }
        known = state;
        alertedAt = now;
        alert(state);
    }

    /** A slot that doesn't exist yet counts as keeping up: Debezium creates it when it starts. */
    private State state() {
        return dsl.fetchOptional(
                        """
                        SELECT wal_status = 'lost',
                               pg_wal_lsn_diff(pg_current_wal_lsn(), confirmed_flush_lsn) > ?
                        FROM pg_replication_slots
                        WHERE slot_name = ?
                        """,
                        behindBytes,
                        slotName)
                .map(
                        slot -> {
                            if (Boolean.TRUE.equals(slot.get(0, Boolean.class))) {
                                return State.LOST;
                            }
                            return Boolean.TRUE.equals(slot.get(1, Boolean.class))
                                    ? State.BEHIND
                                    : State.KEEPING_UP;
                        })
                .orElse(State.KEEPING_UP);
    }

    private void alert(State state) {
        if (state == State.LOST) {
            log.error(
                    Alerts.ALERT,
                    "Replication slot {} is lost: no event leaves this service, though Debezium"
                            + " reports RUNNING. Run infra/debezium/repair-lost-slot.sh before the"
                            + " outbox purges the waiting events",
                    slotName);
        } else {
            log.error(
                    Alerts.ALERT,
                    "Replication slot {} is falling behind: more than {} MB of WAL waits for"
                            + " Debezium. Get its connector running before Postgres drops that WAL",
                    slotName,
                    behindBytes / (1024 * 1024));
        }
    }
}
