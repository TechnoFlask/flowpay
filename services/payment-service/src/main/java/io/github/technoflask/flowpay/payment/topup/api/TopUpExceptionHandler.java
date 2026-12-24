package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.shared.api.UnavailableProblem;
import io.github.technoflask.flowpay.payment.topup.api.dto.TopUpResponse;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.github.technoflask.flowpay.payment.topup.usecase.IdempotencyKeyReusedException;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.idempotency.IdempotencyProblems;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Requests that couldn't start a Top-up, as problems, for the Top-up controller only. Ordered
 * before the platform's advice, which answers everything else.
 */
@RestControllerAdvice(assignableTypes = TopUpController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
class TopUpExceptionHandler {

    /** Long enough that a brief outage has passed; nobody knows how long a real one lasts. */
    private static final Duration RETRY_AFTER = Duration.ofSeconds(30);

    /**
     * The minimum travels as data, for the app to word. Nothing is written, so a corrected request
     * may reuse its key.
     */
    @ExceptionHandler(TopUp.BelowMinimumException.class)
    ResponseEntity<ProblemDetail> belowMinimum(TopUp.BelowMinimumException e) {
        ProblemDetail problem =
                Problems.of(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "PAYMENT_TOP_UP_BELOW_MINIMUM",
                        "The amount is under the smallest top-up.");
        problem.setProperty("minimum", TopUpResponse.Amount.of(e.minimum()));
        return ResponseEntity.unprocessableContent().body(problem);
    }

    /** The same 422 {@code @Idempotent} gives, so clients see one rule across the API. */
    @ExceptionHandler(IdempotencyKeyReusedException.class)
    ResponseEntity<ProblemDetail> keyReused() {
        return ResponseEntity.unprocessableContent().body(IdempotencyProblems.reused().getBody());
    }

    /**
     * Temporal can't be reached. Unlike {@code PAYMENT_TOP_UP_FAILED}'s 500, which needs a new key,
     * this wants the same key again: the Top-up stays CREATED, and the repeat starts it, or joins
     * it if it had started after all. A WARN, not an alert: one alarm for "Temporal is down" is the
     * infrastructure's job, not one per request.
     */
    @ExceptionHandler(TopUpSaga.UnavailableException.class)
    ResponseEntity<ProblemDetail> unavailable(TopUpSaga.UnavailableException e) {
        log.warn("A Top-up couldn't start: {}", e.getMessage());
        return UnavailableProblem.of(
                "Top-ups are unavailable right now; nothing was charged. Try again later with the"
                        + " same Idempotency-Key.",
                RETRY_AFTER);
    }
}
