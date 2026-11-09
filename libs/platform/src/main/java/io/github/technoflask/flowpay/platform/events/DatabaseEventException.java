package io.github.technoflask.flowpay.platform.events;

/**
 * A database failure while processing an event that retrying may cure: an Expected constraint
 * violation (another delivery won a race; the retry sees the winner) or a transient error. It
 * stands in for the original exception, which is dropped: Spring Kafka logs a failure and copies
 * its message and stack trace into the DLT record, and the driver's message carries row values
 * (ADR-0007).
 */
public class DatabaseEventException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    DatabaseEventException(String message) {
        super(message);
    }
}
