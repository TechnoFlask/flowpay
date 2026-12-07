package io.github.technoflask.flowpay.contracts.activities.wallet;

import java.util.Objects;
import java.util.UUID;

/**
 * Input of {@code HoldForDispute} v1.
 *
 * @param disputeId Stripe's dispute id, opaque; the hold is keyed by it, which makes the activity
 *     idempotent
 * @param topUpId the disputed top-up; wallet-service finds the Wallet through its Funding
 * @param amount the disputed amount, a plain decimal string in the currency's scale, e.g. {@code
 *     "500.00"} (ADR-0004)
 * @param currency ISO 4217, e.g. {@code INR}
 */
public record HoldForDisputeRequest(
        String disputeId, UUID topUpId, String amount, String currency) {
    public HoldForDisputeRequest {
        Objects.requireNonNull(disputeId, "disputeId");
        Objects.requireNonNull(topUpId, "topUpId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
    }
}
