package io.github.technoflask.flowpay.platform.retention;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.inline;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.val;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

/**
 * Deletes a table's rows older than its retention window, oldest first, in batches of {@value
 * #BATCH_SIZE}. Used for the outbox and the inbox, which both outlive their use only as a safety
 * net, and for expired idempotency keys (a zero retention on {@code expires_at}).
 *
 * <p>Every instance of a service runs the purge against the service's own database; no other party
 * touches it. One instance purges a table at a time: the run holds a session advisory lock ({@link
 * #lockKey}), and an instance that cannot take it skips the run. Without it, concurrent deletes
 * would queue on each other's row locks and could deadlock. ({@code FOR UPDATE SKIP LOCKED} would
 * need the UPDATE privilege, which the app roles do not have on these tables.)
 *
 * <p>Each batch is one statement in its own transaction, so locks and WAL stay small. Rows are
 * picked by {@code ctid}, so any table works whatever its key. A committed row is never updated (an
 * idempotency key's response is written in the transaction that inserts it), so a row's {@code
 * ctid} does not move under the statement.
 */
public class RetentionPurge {

    static final int BATCH_SIZE = 1000;

    private final DSLContext dsl;
    private final Clock clock;
    private final String table;
    private final String timeColumn;
    private final Duration retention;

    /**
     * @param table the table, from code only: its name becomes part of the lock key's SQL
     * @param timeColumn the {@code timestamptz} column the retention counts from; it should be
     *     indexed
     */
    public RetentionPurge(
            DSLContext dsl, Clock clock, String table, String timeColumn, Duration retention) {
        this.dsl = dsl;
        this.clock = clock;
        this.table = table;
        this.timeColumn = timeColumn;
        this.retention = retention;
    }

    /** The advisory lock's key for a table, as SQL; advisory locks are per database. */
    public static String lockKey(String table) {
        return "hashtextextended('flowpay." + table + ".purge', 0)";
    }

    public String table() {
        return table;
    }

    /**
     * Deletes the rows from before the retention window, unless another instance is purging this
     * table.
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

    private boolean advisoryLock(Connection connection, String function) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet result =
                        statement.executeQuery("SELECT " + function + "(" + lockKey(table) + ")")) {
            return result.next() && result.getBoolean(1);
        }
    }

    private int deleteInBatches(OffsetDateTime cutoff) {
        int total = 0;
        int deleted;
        do {
            // ctid = ANY(ARRAY(...)) runs as a TID scan, unlike ctid IN (subquery).
            deleted =
                    dsl.execute(
                            "DELETE FROM {0} WHERE ctid = ANY(ARRAY("
                                    + "SELECT ctid FROM {0} WHERE {1} < {2} ORDER BY {1} LIMIT {3}))",
                            DSL.table(name(table)),
                            field(name(timeColumn)),
                            val(cutoff),
                            inline(BATCH_SIZE));
            total += deleted;
        } while (deleted == BATCH_SIZE);
        return total;
    }
}
