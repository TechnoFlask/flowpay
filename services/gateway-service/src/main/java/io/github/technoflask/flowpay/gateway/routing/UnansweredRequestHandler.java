package io.github.technoflask.flowpay.gateway.routing;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.technoflask.flowpay.platform.Problems;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.ResourceAccessException;

/**
 * Answers for a service that didn't. What the client may do next depends on whether the service
 * could have received the request:
 *
 * <ul>
 *   <li>no connection was made, or the service's circuit breaker is open: it never arrived, so
 *       nothing happened. 503, try again;
 *   <li>it took too long, or the connection broke: it may have been carried out. 504 or 502, and
 *       the client finds out by repeating it with the same {@code Idempotency-Key}.
 * </ul>
 *
 * The gateway never repeats a request itself, for the same reason. A service's own answer, errors
 * included, passes through untouched and never gets here.
 */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
class UnansweredRequestHandler {

    private static final String RETRY_AFTER_SECONDS = "5";
    private static final String OUTCOME_UNKNOWN =
            " It may still have been carried out. If you repeat it, use the same Idempotency-Key.";

    @ExceptionHandler(ResourceAccessException.class)
    ResponseEntity<ProblemDetail> unanswered(ResourceAccessException ex) {
        Throwable cause = ex.getCause();
        log.warn("A service didn't answer: {}", String.valueOf(cause));
        if (neverArrived(cause)) {
            return notCarriedOut();
        }
        if (cause instanceof HttpTimeoutException) {
            return outcomeUnknown(
                    HttpStatus.GATEWAY_TIMEOUT, "GATEWAY_TIMEOUT", "The request took too long.");
        }
        return outcomeUnknown(
                HttpStatus.BAD_GATEWAY, "BAD_GATEWAY", "The connection broke before an answer.");
    }

    /** Not logged: the breaker's opening was, and the request log has the 503. */
    @ExceptionHandler(CallNotPermittedException.class)
    ResponseEntity<ProblemDetail> breakerOpen() {
        return notCarriedOut();
    }

    private static boolean neverArrived(@Nullable Throwable cause) {
        return cause instanceof ConnectException || cause instanceof HttpConnectTimeoutException;
    }

    private static ResponseEntity<ProblemDetail> notCarriedOut() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, RETRY_AFTER_SECONDS)
                .body(
                        Problems.of(
                                HttpStatus.SERVICE_UNAVAILABLE,
                                "TEMPORARILY_UNAVAILABLE",
                                "The request was not carried out. Try again shortly."));
    }

    private static ResponseEntity<ProblemDetail> outcomeUnknown(
            HttpStatus status, String code, String what) {
        return ResponseEntity.status(status)
                .body(Problems.of(status, code, what + OUTCOME_UNKNOWN));
    }
}
