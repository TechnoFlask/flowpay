package io.github.technoflask.flowpay.platform.idempotency;

import io.github.technoflask.flowpay.platform.Problems;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The client errors of an idempotent endpoint, as ADR-0012 problems. */
final class IdempotencyProblems {

    /**
     * 1 to 255 printable ASCII characters without spaces: opaque to the server, as Stripe and the
     * IETF draft treat it. Our clients send a UUID. 255 is also the column's CHECK.
     */
    static final Pattern KEY_FORMAT = Pattern.compile("[\\x21-\\x7E]{1,255}");

    private IdempotencyProblems() {}

    /**
     * @return the key, valid
     * @throws ErrorResponseException 400 if it is missing or malformed
     */
    static String requireValidKey(String key) {
        if (key == null || key.isEmpty()) {
            throw new ErrorResponseException(
                    HttpStatus.BAD_REQUEST,
                    Problems.of(
                            HttpStatus.BAD_REQUEST,
                            "IDEMPOTENCY_KEY_MISSING",
                            "This request needs an Idempotency-Key header."),
                    null);
        }
        if (!KEY_FORMAT.matcher(key).matches()) {
            throw new ErrorResponseException(
                    HttpStatus.BAD_REQUEST,
                    Problems.of(
                            HttpStatus.BAD_REQUEST,
                            "IDEMPOTENCY_KEY_INVALID",
                            "The Idempotency-Key must be 1 to 255 printable ASCII characters"
                                    + " without spaces, such as a UUID."),
                    null);
        }
        return key;
    }

    /** 422: the key was used for another request; the client must not reuse keys. */
    static ErrorResponseException reused() {
        return new ErrorResponseException(
                HttpStatus.UNPROCESSABLE_CONTENT,
                Problems.of(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "IDEMPOTENCY_KEY_REUSED",
                        "This Idempotency-Key was already used for a different request."),
                null);
    }
}
