package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.github.technoflask.flowpay.platform.Problems;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** The {@code ops} endpoints' failures that aren't the platform's 500 (S-21.14). */
@RestControllerAdvice(
        assignableTypes = {ManualSettlementController.class, RefundRetryController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
class OpsExceptionHandler {

    /** Temporal can't take the decision now; nothing was done, so trying again is safe. */
    @ExceptionHandler(TopUpSaga.UnavailableException.class)
    ResponseEntity<ProblemDetail> unavailable(TopUpSaga.UnavailableException e) {
        log.warn("An operator's decision didn't reach its workflow: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(
                        Problems.of(
                                HttpStatus.SERVICE_UNAVAILABLE,
                                "TEMPORARILY_UNAVAILABLE",
                                "Try again shortly."));
    }
}
