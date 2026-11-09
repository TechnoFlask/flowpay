package io.github.technoflask.flowpay.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

class ProblemsTest {

    @Test
    void codeBecomesTheTypeUrnAndACodeProperty() {
        ProblemDetail problem = Problems.of(HttpStatus.CONFLICT, "KYC_APPLICATION_OPEN", "Open.");

        assertThat(problem.getType()).hasToString("urn:flowpay:problem:KYC_APPLICATION_OPEN");
        assertThat(problem.getProperties()).containsEntry(Problems.CODE, "KYC_APPLICATION_OPEN");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not-found", "not_found", "Not_Found", "_NOT_FOUND", "NOT__FOUND"})
    void codeMustBeUpperSnakeCase(String code) {
        assertThatThrownBy(() -> Problems.of(HttpStatus.CONFLICT, code, "x"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void defaultsDeriveTheCodeFromTheStatus() {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);

        Problems.fillDefaults(problem);

        assertThat(problem.getProperties()).containsEntry(Problems.CODE, "UNSUPPORTED_MEDIA_TYPE");
        assertThat(problem.getType()).hasToString("urn:flowpay:problem:UNSUPPORTED_MEDIA_TYPE");
    }

    @Test
    void defaultsForAnUnknownStatusUseItsNumber() {
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatusCode.valueOf(599));

        Problems.fillDefaults(problem);

        assertThat(problem.getProperties()).containsEntry(Problems.CODE, "HTTP_599");
    }
}
