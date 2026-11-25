package io.github.technoflask.flowpay.contracts.events.wallet;

import java.time.Instant;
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
    public static final int VERSION = 1;
}
