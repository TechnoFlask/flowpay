package io.github.technoflask.flowpay.platform.outbox;

import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.ID;
import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.OCCURRED_AT;
import static io.github.technoflask.flowpay.platform.outbox.OutboxTable.OUTBOX;
import static org.jooq.impl.DSL.select;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.jooq.DSLContext;

/**
 * Deletes outbox rows older than the retention window, oldest first, in batches of {@value
 * #BATCH_SIZE}.
 *
 * <p>Every instance of a service runs the purge against the service's own database; no other party
 * touches it. One instance purges at a time: the run holds a session advisory lock ({@value
 * #LOCK_KEY}), and an instance that cannot take it skips the run. Without it, concurrent deletes
 * would queue on each other's row locks and could deadlock. ({@code FOR UPDATE SKIP LOCKED} would
 * need the UPDATE privilege, which the app role does not have on the outbox.)
 *
 * <p>Each batch is one statement in its own transaction, so locks and WAL stay small. The
 * publication carries inserts only, so the deletes never reach Kafka.
 */
public class OutboxPurge {

    static final int BATCH_SIZE = 1000;

    /** The advisory lock's key, as SQL; advisory locks are per database. */
    public static final String LOCK_KEY = "hashtextextended('flowpay.outbox.purge', 0)";

    private final DSLContext dsl;
    private final Clock clock;
    private final Duration retention;

    public OutboxPurge(DSLContext dsl, Clock clock, Duration retention) {
        this.dsl = dsl;
        this.clock = clock;
        this.retention = retention;
    }

    /**
     * Deletes the rows that occurred before the retention window, unless another instance is
     * purging.
     *
     * @return the number of rows deleted by this call
     */
    public int purge() {
        OffsetDateTime cutoff = OffsetDateTime.now(clock).minus(retention);
        // The lock belongs to the connection that took it, so that connection is held for the
        // run; the deletes may use any other.
        return dsl.connectionResult(
                lockConnection -> {
                    if (!advisoryLock(lockConnection, "pg_try_advisory_lock")) {
                        return 0;
                    }
                    try {
                        return deleteInBatches(cutoff);
                    } finally {
                        advisoryLock(lockConnection, "pg_advisory_unlock");
                    }
                });
    }

    private static boolean advisoryLock(Connection connection, String function)
            throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet result =
                        statement.executeQuery("SELECT " + function + "(" + LOCK_KEY + ")")) {
            return result.next() && result.getBoolean(1);
        }
    }

    private int deleteInBatches(OffsetDateTime cutoff) {
        int total = 0;
        int deleted;
        do {
            deleted =
                    dsl.deleteFrom(OUTBOX)
                            .where(
                                    ID.in(
                                            select(ID)
                                                    .from(OUTBOX)
                                                    .where(OCCURRED_AT.lt(cutoff))
                                                    .orderBy(OCCURRED_AT)
                                                    .limit(BATCH_SIZE)))
                            .execute();
            total += deleted;
        } while (deleted == BATCH_SIZE);
        return total;
    }
}
