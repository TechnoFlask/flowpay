package io.github.technoflask.flowpay.wallet.dispute.usecase.exception;

/**
 * A hold request contradicts what wallet-service knows: the top-up's Funding isn't Completed, the
 * disputed amount is in another currency or more than the Funding, or the dispute id already holds
 * for another top-up or amount. payment-service asks only for a FUNDED Top-up, so the two services
 * disagree: a bug, not a business case. Retrying would only fail again. Nothing is written.
 */
public class DisputeHoldMismatchException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DisputeHoldMismatchException(String message) {
        super(message);
    }
}
