package io.github.technoflask.flowpay.payment.reconciliation.domain;

import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;

/**
 * What a Top-up's state says Stripe's statement should show (S-24.2). Exhaustive switches, so a new
 * state doesn't compile until it says what it expects.
 */
public enum Expected {
    /** The state says this money never moved. */
    NONE,
    /** The state is still moving towards it: the money may already have moved (S-24.4). */
    MAY_ARRIVE,
    /** The state says this money moved. */
    YES;

    /** A charge: the card was charged. */
    public static Expected charge(TopUpState state) {
        return switch (state) {
            case CREATED, REFUSED, FAILED, CANCELLED -> NONE;
            // The Customer paid moments ago and the webhook is on its way.
            case AWAITING_PAYMENT -> MAY_ARRIVE;
            case PAID,
                    FUNDED,
                    REFUNDING,
                    REFUNDED,
                    REFUND_FAILED,
                    REFUND_NEEDS_ATTENTION,
                    REFUNDED_MANUALLY,
                    DISPUTED ->
                    YES;
        };
    }

    /**
     * A refund line, made when the refund was created. REFUND_FAILED and REFUNDED_MANUALLY keep the
     * refund that failed, if Stripe made one. REFUND_NEEDS_ATTENTION records none, but Stripe may
     * have made one before the step recording it broke. It stays a mismatch on purpose: an operator
     * who doesn't know of that refund could pay the Customer a second time.
     */
    public static Expected refund(TopUpState state) {
        return switch (state) {
            case REFUNDED, REFUND_FAILED, REFUNDED_MANUALLY -> YES;
            // The refund is made, and its outcome not yet recorded.
            case PAID, REFUNDING -> MAY_ARRIVE;
            case CREATED,
                    REFUSED,
                    FAILED,
                    AWAITING_PAYMENT,
                    CANCELLED,
                    FUNDED,
                    REFUND_NEEDS_ATTENTION,
                    DISPUTED ->
                    NONE;
        };
    }

    /** A refund failure line: the refund's money came back to us. */
    public static Expected refundFailure(TopUpState state) {
        return switch (state) {
            case REFUND_FAILED, REFUNDED_MANUALLY, REFUND_NEEDS_ATTENTION -> YES;
            // The refund.failed webhook moves these, a REFUNDED one up to 30 days later. If the
            // webhook was lost, the second look's mismatch is what tells a human.
            case REFUNDING, REFUNDED -> MAY_ARRIVE;
            case CREATED, REFUSED, FAILED, AWAITING_PAYMENT, CANCELLED, PAID, FUNDED, DISPUTED ->
                    NONE;
        };
    }
}
