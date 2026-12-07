package io.github.technoflask.flowpay.wallet.dispute.usecase.exception;

import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHoldStatus;

/**
 * A hold already resolved one way was asked to resolve the other: released then forfeited, or the
 * reverse. A late win after a loss alerts a human and moves no money, so the workflow never asks
 * for this; getting here is a bug. Retrying would only fail again. Nothing is written.
 */
public class DisputeHoldConflictException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DisputeHoldConflictException(
            String disputeId, DisputeHoldStatus actual, DisputeHoldStatus requested) {
        super("Dispute hold " + disputeId + " is " + actual + "; refusing to make it " + requested);
    }
}
