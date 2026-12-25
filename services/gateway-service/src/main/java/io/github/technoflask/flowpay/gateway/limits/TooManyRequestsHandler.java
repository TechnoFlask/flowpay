package io.github.technoflask.flowpay.gateway.limits;

import io.github.technoflask.flowpay.platform.Problems;
import java.time.Duration;
import lombok.Getter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** 429, with the seconds to wait in {@code Retry-After}. Nothing was forwarded. */
@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class TooManyRequestsHandler {

    @ExceptionHandler(TooManyRequestsException.class)
    ResponseEntity<ProblemDetail> tooMany(TooManyRequestsException ex) {
        // Rounded up: a second too early would only be refused again.
        long seconds = ex.getRetryAfter().plusSeconds(1).minusNanos(1).toSeconds();
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(seconds))
                .body(
                        Problems.of(
                                HttpStatus.TOO_MANY_REQUESTS,
                                "TOO_MANY_REQUESTS",
                                "The request was not carried out. Too many requests: try again in "
                                        + seconds
                                        + " s."));
    }

    /** The caller is over a limit, and may try again after this long. */
    @Getter
    static class TooManyRequestsException extends RuntimeException {

        private final Duration retryAfter;

        TooManyRequestsException(Duration retryAfter) {
            super("Too many requests");
            this.retryAfter = retryAfter;
        }
    }
}
