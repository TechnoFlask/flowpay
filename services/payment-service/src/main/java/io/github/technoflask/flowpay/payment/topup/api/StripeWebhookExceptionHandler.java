package io.github.technoflask.flowpay.payment.topup.api;

import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.github.technoflask.flowpay.platform.Alerts;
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

/**
 * The webhook's failures, as Stripe should read them (S-20.8). Only our own failures are 5xx,
 * because Stripe retries those for days; an unknown error falls through to the platform's 500, also
 * retried.
 */
@RestControllerAdvice(assignableTypes = StripeWebhookController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
class StripeWebhookExceptionHandler {

    /** Not from Stripe, or a replay: nothing was done, and a retry won't change that. */
    @ExceptionHandler(PaymentEvents.InvalidSignatureException.class)
    ResponseEntity<ProblemDetail> invalidSignature(PaymentEvents.InvalidSignatureException e) {
        log.warn("Refused a Stripe webhook: {}", e.getMessage());
        return ResponseEntity.badRequest()
                .body(
                        Problems.of(
                                HttpStatus.BAD_REQUEST,
                                "PAYMENT_WEBHOOK_SIGNATURE_INVALID",
                                "The Stripe-Signature header doesn't verify."));
    }

    /** We have no signing secret: Stripe keeps retrying until we do. */
    @ExceptionHandler(PaymentEvents.NotConfiguredException.class)
    ResponseEntity<ProblemDetail> notConfigured(PaymentEvents.NotConfiguredException e) {
        log.error(Alerts.ALERT, "Stripe webhook received but not verifiable: {}", e.getMessage());
        return ResponseEntity.internalServerError()
                .body(
                        Problems.of(
                                HttpStatus.INTERNAL_SERVER_ERROR,
                                "PAYMENT_WEBHOOK_NOT_CONFIGURED",
                                "Webhooks can't be verified yet."));
    }

    /** Temporal can't take the signal now; Stripe's retry will deliver it. */
    @ExceptionHandler(TopUpSaga.UnavailableException.class)
    ResponseEntity<ProblemDetail> unavailable(TopUpSaga.UnavailableException e) {
        log.warn("Stripe webhook not delivered to its workflow: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "1")
                .body(
                        Problems.of(
                                HttpStatus.SERVICE_UNAVAILABLE,
                                "TEMPORARILY_UNAVAILABLE",
                                "Try again shortly."));
    }
}
