package io.github.technoflask.flowpay.wallet.dispute.usecase.exception;

/**
 * No hold for this dispute id, yet it was asked to be released or forfeited. The Dispute workflow
 * always runs the hold first (a loss seen first runs hold, then forfeit), so this is a bug or a
 * misrouted call. Retrying would only fail again. Nothing is written.
 */
public class DisputeHoldNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DisputeHoldNotFoundException(String disputeId) {
        super("No dispute hold for dispute " + disputeId);
    }
}
