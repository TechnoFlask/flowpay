package io.github.technoflask.flowpay.payment.topup.domain;

/**
 * The payment provider won't refund a charge the Customer has disputed with their bank: the dispute
 * itself is already bringing the money back (S-21.5). Not a failure to retry, and not a refund that
 * failed.
 */
public class ChargeDisputedException extends RuntimeException {

    public ChargeDisputedException(String paymentIntentId, Throwable cause) {
        super("The charge for " + paymentIntentId + " is disputed; it can't be refunded", cause);
    }
}
