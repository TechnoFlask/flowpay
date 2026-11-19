package io.github.technoflask.flowpay.platform.constraints;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Describes a database exception the way ADR-0007 allows it to be logged. The driver's, jOOQ's and
 * Spring's messages carry SQL, bind values and row values, so none of them is ever kept.
 */
public final class DatabaseErrors {

    private DatabaseErrors() {}

    /** Whether the exception, or anything in its cause chain, came from the database layer. */
    public static boolean isDatabaseError(Throwable ex) {
        for (Throwable t : causeChain(ex)) {
            String name = t.getClass().getName();
            if (t instanceof SQLException
                    || name.startsWith("org.springframework.dao.")
                    || name.startsWith("org.jooq.exception.")) {
                return true;
            }
        }
        return false;
    }

    /** The first SQLSTATE in the cause chain, or {@code null} if there is none. */
    public static @Nullable String sqlState(Throwable ex) {
        for (Throwable t : causeChain(ex)) {
            if (t instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    /**
     * The exception types, the first SQLSTATE and where it was thrown: enough to find the code,
     * with no message from any layer.
     */
    public static String summary(Throwable ex) {
        List<String> types = new ArrayList<>();
        String sqlState = null;
        for (Throwable t : causeChain(ex)) {
            types.add(t.getClass().getName());
            if (sqlState == null && t instanceof SQLException sql) {
                sqlState = sql.getSQLState();
            }
        }
        StackTraceElement[] trace = ex.getStackTrace();
        return "types="
                + String.join(" <- ", types)
                + ", sqlState="
                + sqlState
                + ", at="
                + (trace.length == 0 ? null : trace[0]);
    }

    private static List<Throwable> causeChain(Throwable ex) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Throwable> chain = new ArrayList<>();
        for (Throwable t = ex; t != null && seen.add(t); t = t.getCause()) {
            chain.add(t);
        }
        return chain;
    }
}
