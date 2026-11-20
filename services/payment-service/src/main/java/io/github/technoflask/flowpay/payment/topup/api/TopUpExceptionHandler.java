package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.topup.api.dto.TopUpResponse;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.usecase.IdempotencyKeyReusedException;
import io.github.technoflask.flowpay.platform.Problems;
import io.github.technoflask.flowpay.platform.idempotency.IdempotencyProblems;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Requests that never become a Top-up, as problems, for the Top-up controller only. Nothing is
 * written for them, so a corrected request may reuse its key. Ordered before the platform's advice,
 * which answers everything else.
 */
@RestControllerAdvice(assignableTypes = TopUpController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class TopUpExceptionHandler {

    /** The minimum travels as data, for the app to word (I-21.12). */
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
}
