package io.github.technoflask.flowpay.platform.events;

import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.EXPECTED;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.VALIDATION_GAP;
import static io.github.technoflask.flowpay.platform.testapp.PostgresErrors.LEAKED_VALUE;
import static io.github.technoflask.flowpay.platform.testapp.PostgresErrors.violation;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.constraints.ConstraintRegistry;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.dao.TransientDataAccessResourceException;

/**
 * ADR-0007 on the consumer path: a database failure leaves the handler with no message from the
 * driver, jOOQ or Spring, because Spring Kafka logs the exception and copies its message and stack
 * trace into the DLT record's headers. Its category decides whether retrying can help.
 */
class EventFailuresTest {

    private static final ConstraintRegistry REGISTRY =
            ConstraintRegistry.of(
                    Map.of("uq_thing_expected", EXPECTED, "ck_thing_validated", VALIDATION_GAP));

    @Test
    void anExpectedViolationStaysRetryableAndKeepsOnlyWhatMayBeLogged() {
        RuntimeException failure =
                EventFailures.sanitize(violation("23505", "uq_thing_expected", "thing"), REGISTRY);

        assertThat(failure).isInstanceOf(DatabaseEventException.class).hasNoCause();
        assertThat(failure.getMessage())
                .contains("EXPECTED", "23505", "uq_thing_expected", "thing")
                .doesNotContain(LEAKED_VALUE);
        assertThat(stackTrace(failure)).doesNotContain(LEAKED_VALUE);
    }

    /** Unregistered means Invariant breach: a bug, which fails the same way on every retry. */
    @Test
    void anInvariantBreachGoesToTheDltAtOnce() {
        RuntimeException failure =
                EventFailures.sanitize(violation("23505", "uq_thing_unknown", "thing"), REGISTRY);

        assertThat(failure).isInstanceOf(NonRetryableEventException.class).hasNoCause();
        assertThat(failure.getMessage())
                .contains("INVARIANT_BREACH", "uq_thing_unknown")
                .doesNotContain(LEAKED_VALUE);
    }

    @Test
    void aValidationGapGoesToTheDltAtOnce() {
        RuntimeException failure =
                EventFailures.sanitize(violation("23514", "ck_thing_validated", "thing"), REGISTRY);

        assertThat(failure).isInstanceOf(NonRetryableEventException.class).hasNoCause();
        assertThat(failure.getMessage()).contains("VALIDATION_GAP").doesNotContain(LEAKED_VALUE);
    }

    @Test
    void anyOtherDatabaseFailureStaysRetryableWithoutItsMessage() {
        RuntimeException failure =
                EventFailures.sanitize(
                        new TransientDataAccessResourceException(
                                "SQL [select ...]; Key (pan)=(" + LEAKED_VALUE + ")"),
                        REGISTRY);

        assertThat(failure).isInstanceOf(DatabaseEventException.class).hasNoCause();
        assertThat(failure.getMessage())
                .contains(TransientDataAccessResourceException.class.getName())
                .doesNotContain(LEAKED_VALUE);
    }

    @Test
    void otherFailuresAreLeftAsTheyAre() {
        IllegalStateException external = new IllegalStateException("Registry unavailable");
        NonRetryableEventException poison = new NonRetryableEventException("Missing header");

        assertThat(EventFailures.sanitize(external, REGISTRY)).isSameAs(external);
        assertThat(EventFailures.sanitize(poison, REGISTRY)).isSameAs(poison);
    }

    private static String stackTrace(Throwable t) {
        StringWriter out = new StringWriter();
        t.printStackTrace(new PrintWriter(out));
        return out.toString();
    }
}
