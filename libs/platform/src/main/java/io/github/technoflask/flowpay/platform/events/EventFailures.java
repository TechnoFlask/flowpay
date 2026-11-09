package io.github.technoflask.flowpay.platform.events;

import io.github.technoflask.flowpay.platform.constraints.ConstraintCategory;
import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import io.github.technoflask.flowpay.platform.constraints.ConstraintViolation;
import io.github.technoflask.flowpay.platform.constraints.DatabaseErrors;
import java.util.Optional;

/**
 * ADR-0007 on the consumer path. A database failure is replaced by an exception that carries only
 * what may be logged (category, SQLSTATE, constraint, table, exception types), because Spring Kafka
 * logs it and writes its message and stack trace into the DLT record's headers.
 *
 * <p>Its category decides whether retrying can help: an Expected violation or a failure that isn't
 * a constraint stays retryable; a Validation gap or an Invariant breach is a bug that fails the
 * same way every time, so it goes to the DLT at once.
 */
final class EventFailures {

    private EventFailures() {}

    static RuntimeException sanitize(RuntimeException failure, ConstraintRegistry constraints) {
        if (failure instanceof NonRetryableEventException
                || failure instanceof DatabaseEventException
                || !DatabaseErrors.isDatabaseError(failure)) {
            return failure;
        }
        Optional<ConstraintViolation> violation = ConstraintViolation.of(failure);
        if (violation.isEmpty()) {
            return new DatabaseEventException(
                    "Database failure: " + DatabaseErrors.summary(failure));
        }
        ConstraintViolation v = violation.get();
        ConstraintCategory category = constraints.categoryOf(v.constraint());
        String message =
                "Constraint violation: category=%s, sqlState=%s, constraint=%s, table=%s, %s"
                        .formatted(
                                category,
                                v.sqlState(),
                                v.constraint(),
                                v.table(),
                                DatabaseErrors.summary(failure));
        return category == ConstraintCategory.EXPECTED
                ? new DatabaseEventException(message)
                : new NonRetryableEventException(message);
    }
}
