package io.github.technoflask.flowpay.platform;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

/** The platform's own problems, each built in one place so every handler answers them alike. */
final class PlatformProblems {

    static final String VALIDATION_FAILED = "VALIDATION_FAILED";

    /** A refusal by the filter chain that no policy or service code names more precisely. */
    static final String ACCESS_DENIED = "ACCESS_DENIED";

    private PlatformProblems() {}

    /** 422, not 400: the request was well-formed, but its content broke a rule (ADR-0007). */
    static ProblemDetail validationFailed() {
        return Problems.of(
                HttpStatus.UNPROCESSABLE_CONTENT, VALIDATION_FAILED, "The request is not valid.");
    }

    /** 403 with a code that says why, revealing nothing else. */
    static ProblemDetail forbidden(String code) {
        return Problems.of(
                HttpStatus.FORBIDDEN, code, "You are not allowed to perform this action.");
    }

    static ProblemDetail internalError() {
        return Problems.of(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "INTERNAL_ERROR",
                "An unexpected error occurred. Quote the traceId when reporting it.");
    }
}
