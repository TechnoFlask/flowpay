package io.github.technoflask.flowpay.gateway.limits;

import java.time.Duration;
import lombok.Getter;

/** The caller is over a {@link Limit}, and may try again after this long. */
@Getter
class TooManyRequestsException extends RuntimeException {

    private final Duration retryAfter;

    TooManyRequestsException(Duration retryAfter) {
        super("Too many requests");
        this.retryAfter = retryAfter;
    }
}
