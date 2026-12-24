package io.github.technoflask.flowpay.payment.dispute.api;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeSaga;
import io.github.technoflask.flowpay.payment.shared.api.UnavailableProblem;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** The dispute {@code ops} endpoints' failures that aren't the platform's 500. */
@RestControllerAdvice(assignableTypes = DisputeOpsController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
class DisputeOpsExceptionHandler {

    /** Temporal can't take the decision now; nothing was done, so trying again is safe. */
    @ExceptionHandler(DisputeSaga.UnavailableException.class)
    ResponseEntity<ProblemDetail> unavailable(DisputeSaga.UnavailableException e) {
        log.warn("An operator's decision didn't reach its dispute workflow: {}", e.getMessage());
        return UnavailableProblem.tryAgainShortly();
    }
}
