package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.shared.api.UnavailableProblem;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayUnavailableException;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** The {@code ops} endpoints' failures that aren't the platform's 500. */
@RestControllerAdvice(assignableTypes = TopUpOpsController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
class OpsExceptionHandler {

    private static final Duration RETRY_AFTER = Duration.ofSeconds(1);

    /** Temporal can't take the request now; nothing was done, so trying again is safe. */
    @ExceptionHandler(TopUpSaga.UnavailableException.class)
    ResponseEntity<ProblemDetail> unavailable(TopUpSaga.UnavailableException e) {
        log.warn("An operator's request didn't reach its workflow: {}", e.getMessage());
        return UnavailableProblem.tryAgainShortly();
    }

    /** Stripe can't say whether it refunded the Customer already, so nothing was settled. */
    @ExceptionHandler(PaymentGatewayUnavailableException.class)
    ResponseEntity<ProblemDetail> unavailable(PaymentGatewayUnavailableException e) {
        log.warn("A manual settlement couldn't be checked at Stripe: {}", e.getMessage());
        return UnavailableProblem.of(
                "Stripe can't be asked for this payment's refunds now, so nothing was recorded."
                        + " Try again shortly.",
                RETRY_AFTER);
    }
}
