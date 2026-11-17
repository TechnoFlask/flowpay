package io.github.technoflask.flowpay.platform;

import static io.github.technoflask.flowpay.platform.constraints.DatabaseErrors.isDatabaseError;
import static io.github.technoflask.flowpay.platform.constraints.DatabaseErrors.sqlState;
import static io.github.technoflask.flowpay.platform.constraints.DatabaseErrors.summary;

import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import io.github.technoflask.flowpay.platform.constraints.ConstraintViolation;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/**
 * How an unhandled database failure is answered and logged. Database exceptions are logged without
 * their messages, which carry SQL, bind values and row values; the answer never carries any of it.
 *
 * <ul>
 *   <li>a constraint violation: by its ADR-0007 category, from the service's {@link
 *       ConstraintRegistry}. A Validation gap is a 422, anything else a 500;
 *   <li>a lock timeout or a deadlock: a 503 with {@code Retry-After} (ADR-0006);
 *   <li>any other database error: a 500.
 * </ul>
 */
@RequiredArgsConstructor
@Slf4j
final class DatabaseFailureAnswers {

    /** {@code lock_not_available}: a wait passed the transaction's {@code lock_timeout}. */
    static final String LOCK_NOT_AVAILABLE = "55P03";

    /** {@code deadlock_detected}: two transactions locked in different orders. */
    static final String DEADLOCK_DETECTED = "40P01";

    /** Seconds; lock waits are capped at a few seconds, so a retry soon after usually succeeds. */
    static final String RETRY_AFTER_SECONDS = "1";

    private final ConstraintRegistry constraints;

    /** A problem and the headers to send with it. */
    record Answer(ProblemDetail problem, HttpHeaders headers) {

        static Answer of(ProblemDetail problem) {
            return new Answer(problem, new HttpHeaders());
        }
    }

    /** The answer to a database failure, already logged; empty if the exception is not one. */
    Optional<Answer> answer(Exception ex) {
        Optional<ConstraintViolation> violation = ConstraintViolation.of(ex);
        if (violation.isPresent()) {
            return Optional.of(constraintViolated(ex, violation.get()));
        }
        String sqlState = sqlState(ex);
        if (sqlState != null
                && (sqlState.equals(LOCK_NOT_AVAILABLE) || sqlState.equals(DEADLOCK_DETECTED))) {
            return Optional.of(lockFailure(ex, sqlState));
        }
        if (isDatabaseError(ex)) {
            log.error("Unhandled database exception: {}", summary(ex));
            return Optional.of(Answer.of(PlatformProblems.internalError()));
        }
        return Optional.empty();
    }

    /**
     * ADR-0007. Expected violations belong to their call site; one that gets here is a bug, and so
     * is everything but a Validation gap.
     */
    private Answer constraintViolated(Exception ex, ConstraintViolation violation) {
        ConstraintCategory category = constraints.categoryOf(violation.constraint());
        logViolation(ex, violation, category);
        return Answer.of(
                category == ConstraintCategory.VALIDATION_GAP
                        ? PlatformProblems.validationFailed()
                        : PlatformProblems.internalError());
    }

    /** Only SQLSTATE, constraint, table and category, never the server's message or detail. */
    private static void logViolation(
            Exception ex, ConstraintViolation violation, ConstraintCategory category) {
        String what =
                switch (category) {
                    case VALIDATION_GAP -> "Validation gap: Java validation missed a database rule";
                    case INVARIANT_BREACH -> "Invariant breach: a database constraint was violated";
                    case EXPECTED ->
                            "Expected constraint violation was not handled at its call site";
                };
        log.error(
                "{}: category={}, sqlState={}, constraint={}, table={}, exception={}",
                what,
                category,
                violation.sqlState(),
                violation.constraint(),
                violation.table(),
                summary(ex));
    }

    /**
     * The transaction has rolled back, so the retry runs afresh. A timeout is contention; a
     * deadlock means the lock ordering was broken, so it is logged as a bug.
     */
    private static Answer lockFailure(Exception ex, String sqlState) {
        if (DEADLOCK_DETECTED.equals(sqlState)) {
            log.error("Deadlock: the lock ordering was violated: {}", summary(ex));
        } else {
            log.warn("Lock timeout: {}", summary(ex));
        }
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS);
        ProblemDetail problem =
                Problems.of(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "TEMPORARILY_UNAVAILABLE",
                        "The request could not be completed right now. Retry it shortly.");
        return new Answer(problem, headers);
    }
}
