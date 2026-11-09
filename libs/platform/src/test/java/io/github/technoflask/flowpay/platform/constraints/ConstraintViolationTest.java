package io.github.technoflask.flowpay.platform.constraints;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testapp.PostgresErrors;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

class ConstraintViolationTest {

    @Test
    void readsSqlStateConstraintAndTableFromTheDriverException() {
        var exception =
                PostgresErrors.violation(
                        "23505", "uq_kyc_application_open_customer", "kyc_application");

        assertThat(ConstraintViolation.of(exception))
                .contains(
                        new ConstraintViolation(
                                "23505", "uq_kyc_application_open_customer", "kyc_application"));
    }

    @Test
    void findsTheDriverExceptionThroughAnyWrapping() {
        var wrapped =
                new IllegalStateException("outer", PostgresErrors.violation("23514", "ck_x", "t"));

        assertThat(ConstraintViolation.of(wrapped))
                .hasValueSatisfying(v -> assertThat(v.constraint()).isEqualTo("ck_x"));
    }

    @Test
    void aViolationWithoutAConstraintNameKeepsItNull() {
        // A NOT NULL violation names the column, not a constraint.
        var exception = PostgresErrors.violation("23502", null, "kyc_application");

        assertThat(ConstraintViolation.of(exception))
                .hasValueSatisfying(v -> assertThat(v.constraint()).isNull());
    }

    @Test
    void otherDatabaseErrorsAreNotViolations() {
        // 40001: serialization failure, not an integrity constraint.
        var exception = PostgresErrors.violation("40001", null, null);

        assertThat(ConstraintViolation.of(exception)).isEmpty();
    }

    @Test
    void anExceptionWithoutADriverCauseIsNotAViolation() {
        assertThat(ConstraintViolation.of(new DataIntegrityViolationException("no cause")))
                .isEmpty();
        assertThat(ConstraintViolation.of(new IllegalStateException())).isEmpty();
    }

    @Test
    void isMatchesTheConstraintName() {
        var violation = new ConstraintViolation("23505", "uq_a", "t");

        assertThat(violation.is("uq_a")).isTrue();
        assertThat(violation.is("uq_b")).isFalse();
    }

    @Test
    void toStringCarriesNoRowValues() {
        var violation =
                ConstraintViolation.of(PostgresErrors.violation("23505", "uq_a", "t"))
                        .orElseThrow();

        assertThat(violation.toString()).doesNotContain(PostgresErrors.LEAKED_VALUE);
    }
}
