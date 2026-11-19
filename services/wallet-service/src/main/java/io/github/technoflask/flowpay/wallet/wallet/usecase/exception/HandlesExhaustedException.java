package io.github.technoflask.flowpay.wallet.wallet.usecase.exception;

/**
 * Every Handle generated for a Wallet was taken. With about 900 crore combinations this means the
 * generator is broken (a fixed seed, say) rather than bad luck, but it is left retryable: the event
 * goes to the DLT after the Kafka retries, from where it can be re-driven once fixed.
 */
public class HandlesExhaustedException extends IllegalStateException {

    public HandlesExhaustedException(int attempts) {
        super("No free Handle in " + attempts + " attempts");
    }
}
