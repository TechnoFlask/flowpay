package io.github.technoflask.flowpay.payment.reconciliation.domain;

/**
 * The kinds of money movement the check reads (S-24.1). Each names the record that owns it
 * (S-24.3): charges and refunds belong to a Top-up, the dispute movements to a Dispute.
 */
public enum LineCategory {
    /** Money in from a card. Matched to the Top-up by its PaymentIntent. */
    CHARGE,
    /** Money back to a card. Matched to the Top-up's refund. */
    REFUND,
    /** A refund's money returned to us: the refund failed after it was made. */
    REFUND_FAILURE,
    /** The card's bank took the money back when the dispute opened. Matched to the Dispute. */
    DISPUTE,
    /** The money given back because we won the dispute. */
    DISPUTE_REVERSAL
}
