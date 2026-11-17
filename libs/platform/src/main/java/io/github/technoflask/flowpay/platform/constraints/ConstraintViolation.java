package io.github.technoflask.flowpay.platform.constraints;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;
import org.springframework.util.ClassUtils;

/**
 * A Postgres integrity-constraint violation (SQLSTATE class 23), reduced to what ADR-0007 allows to
 * be logged: SQLSTATE, constraint name and table. The server's message and detail carry row values,
 * so they are never kept.
 *
 * <p>Call sites that own an {@link ConstraintCategory#EXPECTED} constraint use {@link #of} on the
 * caught exception and {@link #is} to recognise it:
 *
 * <pre>{@code
 * try {
 *     insert(application);
 * } catch (DataIntegrityViolationException e) {
 *     if (ConstraintViolation.of(e).filter(v -> v.is("uq_kyc_application_open_customer"))
 *             .isPresent()) {
 *         return new ApplicationAlreadyOpen();
 *     }
 *     throw e;
 * }
 * }</pre>
 *
 * @param constraint null when Postgres names none (a NOT NULL violation names the column)
 * @param table null when Postgres names none
 */
public record ConstraintViolation(
        String sqlState, @Nullable String constraint, @Nullable String table) {

    /** Services bring the driver; the platform compiles against it but does not ship it. */
    private static final boolean DRIVER_PRESENT =
            ClassUtils.isPresent(
                    "org.postgresql.util.PSQLException",
                    ConstraintViolation.class.getClassLoader());

    private static final String INTEGRITY_CONSTRAINT_VIOLATION_CLASS = "23";

    public ConstraintViolation {
        Objects.requireNonNull(sqlState, "sqlState");
    }

    /**
     * Finds the violation anywhere in the cause chain, whichever layer wrapped it (Spring's
     * DataAccessException, jOOQ's, or a service's own).
     */
    public static Optional<ConstraintViolation> of(Throwable exception) {
        return DRIVER_PRESENT ? Postgres.find(exception) : Optional.empty();
    }

    public boolean is(String constraintName) {
        return constraintName.equals(constraint);
    }

    /** Loaded only when the driver is on the classpath. */
    private static final class Postgres {

        static Optional<ConstraintViolation> find(Throwable exception) {
            Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Throwable t = exception; t != null && seen.add(t); t = t.getCause()) {
                if (t instanceof PSQLException psql) {
                    ServerErrorMessage server = psql.getServerErrorMessage();
                    String sqlState = server == null ? psql.getSQLState() : server.getSQLState();
                    if (sqlState == null
                            || !sqlState.startsWith(INTEGRITY_CONSTRAINT_VIOLATION_CLASS)) {
                        return Optional.empty();
                    }
                    return Optional.of(
                            new ConstraintViolation(
                                    sqlState,
                                    server == null ? null : server.getConstraint(),
                                    server == null ? null : server.getTable()));
                }
            }
            return Optional.empty();
        }
    }
}
