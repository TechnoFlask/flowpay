package io.github.technoflask.flowpay.platform.events;

/**
 * An event that can never be processed as it is: malformed headers, a payload that does not
 * deserialize or validate, or an unknown version of a handled type. The error handler sends it to
 * the DLT at once, without retrying, so it does not hold up the partition.
 */
public class NonRetryableEventException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NonRetryableEventException(String message) {
        super(message);
    }

    public NonRetryableEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
