package io.github.technoflask.flowpay.payment.dispute.domain;

/**
 * The workflow that runs a dispute (S-16.15), as the webhook sees it. Temporal is one adapter; the
 * use cases don't know it.
 */
public interface DisputeSaga {

    /**
     * Gives the dispute's workflow the provider's news, starting a run if none is running for the
     * dispute (Signal-With-Start). A run that ended can start again: a late win (S-22.5) needs it,
     * and the Dispute record is what stops a repeat from moving money twice (S-22.4). Safe to
     * repeat.
     *
     * @throws UnavailableException if the workflow engine can't be reached; worth retrying
     */
    void tell(DisputeNews news);

    /** The workflow engine can't be reached right now. */
    class UnavailableException extends RuntimeException {
        public UnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
