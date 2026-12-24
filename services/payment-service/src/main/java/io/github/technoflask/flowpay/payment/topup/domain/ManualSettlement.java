package io.github.technoflask.flowpay.payment.topup.domain;

import java.util.UUID;

/**
 * The proof that a refund was paid back outside Stripe, kept on the Top-up's row for as long as the
 * row lives. Never shown to the Customer.
 *
 * @param settledBy the operator who recorded it, from their token
 * @param reference the payment's own reference, such as the bank transfer's
 */
public record ManualSettlement(UUID settledBy, String reference) {

    /** The same payment: an operator may repeat their own request, or a colleague's. */
    public boolean isSamePaymentAs(ManualSettlement other) {
        return reference.equals(other.reference);
    }
}
