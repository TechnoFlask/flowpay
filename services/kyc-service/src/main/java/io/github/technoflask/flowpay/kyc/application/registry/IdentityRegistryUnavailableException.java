package io.github.technoflask.flowpay.kyc.application.registry;

/**
 * The Identity Registry could not answer this time: a timeout, an outage or an error on its side.
 * Retryable, and never a reason to reject. The message must not carry identity details.
 */
public class IdentityRegistryUnavailableException extends RuntimeException {

    public IdentityRegistryUnavailableException(String message) {
        super(message);
    }

    public IdentityRegistryUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
