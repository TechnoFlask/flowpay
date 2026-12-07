package io.github.technoflask.flowpay.contracts.events.wallet;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Payload of {@code flowpay.wallet.DisputeHoldForfeited} v1, on topic {@code
 * flowpay.wallet.wallet}, keyed by the Wallet id (also {@code ce_subject}). The dispute was lost:
 * {@code heldAmount} left the Disputed account for Funding Clearing, since it went back to the
 * card; notification-service tells the owner. Only when money had been held. Fields as {@link
 * DisputeHoldPlaced}.
 */
public record DisputeHoldForfeited(
        UUID fundingId,
        UUID walletId,
        UUID customerId,
        String heldAmount,
        String currency,
        String fundingAmount,
        Instant fundingOpenedAt) {

    public static final String TYPE = "flowpay.wallet.DisputeHoldForfeited";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.wallet.wallet";

    public static final int VERSION = 1;

    public DisputeHoldForfeited {
        Objects.requireNonNull(fundingId, "fundingId");
        Objects.requireNonNull(walletId, "walletId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(heldAmount, "heldAmount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(fundingAmount, "fundingAmount");
        Objects.requireNonNull(fundingOpenedAt, "fundingOpenedAt");
    }
}
