package io.github.technoflask.flowpay.contracts.activities.wallet;

import java.util.Objects;
import java.util.UUID;

/**
 * Input of {@code OpenFunding} v1.
 *
 * @param topUpId payment-service's top-up id; the Funding is keyed by it, which makes the activity
 *     idempotent
 * @param customerId the Customer whose Wallet is funded (the top-up's owner)
 * @param amount a plain decimal string in the currency's scale, e.g. {@code "500.00"} (ADR-0004)
 * @param currency ISO 4217, e.g. {@code INR}
 */
public record OpenFundingRequest(UUID topUpId, UUID customerId, String amount, String currency) {
    public OpenFundingRequest {
        Objects.requireNonNull(topUpId, "topUpId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
    }
}
