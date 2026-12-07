package io.github.technoflask.flowpay.contracts.activities.wallet;

import java.util.Objects;

/**
 * Result of {@code HoldForDispute}, {@code ReleaseDisputeHold} and {@code ForfeitDisputeHold} v1.
 *
 * @param heldAmount what the hold took from the Main Balance, and so what a release or forfeit
 *     moved; may be {@code "0.00"}. A plain decimal string in the currency's scale (ADR-0004)
 * @param currency ISO 4217, e.g. {@code INR}
 */
public record DisputeHoldResult(String heldAmount, String currency) {
    public DisputeHoldResult {
        Objects.requireNonNull(heldAmount, "heldAmount");
        Objects.requireNonNull(currency, "currency");
    }
}
