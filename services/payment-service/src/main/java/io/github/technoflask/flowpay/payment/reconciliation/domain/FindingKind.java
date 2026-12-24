package io.github.technoflask.flowpay.payment.reconciliation.domain;

/**
 * What kind of disagreement a finding is (S-24.2, S-24.3). Same values as {@code
 * ck_reconciliation_finding_kind}. "Unknown": Stripe moved money for something we have no record
 * of. "Unexpected": we have the record, but its state says that money shouldn't have moved.
 * "Missing": our record says money moved, Stripe doesn't.
 */
public enum FindingKind {
    /** A charge whose PaymentIntent is no Top-up of ours. */
    CHARGE_UNKNOWN,
    /** A charge on a Top-up whose state says no card was charged (CANCELLED, FAILED, …). */
    CHARGE_UNEXPECTED,
    /** A Top-up whose state says the card was charged, with no succeeded payment at Stripe. */
    CHARGE_MISSING,
    /** A Top-up still PAID: the card is charged and the Wallet isn't funded, nor refunded. */
    CHARGE_NOT_FUNDED,
    /** A refund, or its failure, on a PaymentIntent that is no Top-up of ours. */
    REFUND_UNKNOWN,
    /**
     * A refund the Top-up doesn't record: one made in Stripe's dashboard, or a succeeded refund on
     * a Top-up we say a human paid back (the Customer may be paid twice).
     */
    REFUND_UNEXPECTED,
    /** A Top-up we say is REFUNDED whose refund hasn't succeeded at Stripe. */
    REFUND_MISSING,
    /** Stripe returned a refund's money to us; the Top-up still says it was refunded. */
    REFUND_FAILURE_UNRECORDED,
    /** A dispute movement on a dispute we have no record of. */
    DISPUTE_UNKNOWN,
    /** A Dispute of ours that Stripe doesn't have. */
    DISPUTE_MISSING,
    /** Stripe's dispute and ours are in different statuses. */
    DISPUTE_STATUS_DIFFERS,
    /** Both sides have it, for different amounts or currencies. */
    AMOUNT_DIFFERS
}
