package io.github.technoflask.flowpay.payment.shared.api;

import io.github.technoflask.flowpay.platform.Problems;
import java.time.Duration;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** 503: something we depend on is out, nothing was done, and the same request may work later. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class UnavailableProblem {

    public static final String CODE = "TEMPORARILY_UNAVAILABLE";

    private static final Duration SHORTLY = Duration.ofSeconds(1);

    /** For a caller that may simply repeat it: an operator, or Stripe's own retries. */
    public static ResponseEntity<ProblemDetail> tryAgainShortly() {
        return of("Try again shortly.", SHORTLY);
    }

    public static ResponseEntity<ProblemDetail> of(String detail, Duration retryAfter) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter.toSeconds()))
                .body(Problems.of(HttpStatus.SERVICE_UNAVAILABLE, CODE, detail));
    }
}
