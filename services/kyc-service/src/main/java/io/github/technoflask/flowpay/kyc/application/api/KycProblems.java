package io.github.technoflask.flowpay.kyc.application.api;

import io.github.technoflask.flowpay.kyc.application.domain.SubmissionCheck;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.Problems.Violation;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** The problem responses of the KYC Application API (m1-features.md). */
final class KycProblems {

    static final String CAN_RESUBMIT_AT = "canResubmitAt";

    private KycProblems() {}

    /**
     * A refused submission (D1). Clients branch on the code: three of the four share a status.
     *
     * @param now the clock's current time, for {@code Retry-After}
     */
    static ResponseEntity<ProblemDetail> refused(SubmissionCheck.Refusal refusal, Instant now) {
        return switch (refusal) {
            case SubmissionCheck.AlreadyVerified() ->
                    conflict("KYC_ALREADY_VERIFIED", "Your identity is already verified.");
            case SubmissionCheck.ReviewRequired() ->
                    conflict(
                            "KYC_REVIEW_REQUIRED",
                            "Your KYC needs a review before you can submit again.");
            case SubmissionCheck.ApplicationOpen() ->
                    conflict(
                            "KYC_APPLICATION_OPEN",
                            "Your KYC application is still being processed.");
            case SubmissionCheck.Cooldown(Instant until) -> cooldown(until, now);
        };
    }

    /**
     * 422 with the field as a JSON pointer, the same shape as the platform's bean-validation
     * problems.
     *
     * @param rule says what is wrong, never the value (it is PII)
     */
    static ResponseEntity<ProblemDetail> invalidField(String field, String rule) {
        ProblemDetail problem =
                Problems.of(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "VALIDATION_FAILED",
                        "The request is not valid.");
        problem.setProperty(
                Problems.ERRORS, List.of(Violation.atPointer(Violation.pointerFor(field), rule)));
        return ResponseEntity.unprocessableContent().body(problem);
    }

    private static ResponseEntity<ProblemDetail> conflict(String code, String detail) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Problems.of(HttpStatus.CONFLICT, code, detail));
    }

    private static ResponseEntity<ProblemDetail> cooldown(Instant until, Instant now) {
        ProblemDetail problem =
                Problems.of(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "KYC_COOLDOWN",
                        "You can submit a new KYC application after the cooldown.");
        problem.setProperty(CAN_RESUBMIT_AT, until.toString());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds(until, now)))
                .body(problem);
    }

    /**
     * Whole seconds, rounded up: a client that waits exactly this long is not refused again. At
     * least 1, since 0 would invite an immediate retry.
     */
    static long retryAfterSeconds(Instant until, Instant now) {
        Duration wait = Duration.between(now, until);
        long seconds = wait.getSeconds() + (wait.getNano() > 0 ? 1 : 0);
        return Math.max(1, seconds);
    }
}
