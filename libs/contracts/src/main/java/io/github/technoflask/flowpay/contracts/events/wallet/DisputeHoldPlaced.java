package io.github.technoflask.flowpay.contracts.events.wallet;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Payload of {@code flowpay.wallet.DisputeHoldPlaced} v1, on topic {@code flowpay.wallet.wallet},
 * keyed by the Wallet id (also {@code ce_subject}), so it stays in order with the Wallet's Funding
 * events. A dispute on a top-up moved {@code heldAmount} from the Main Balance to the Disputed
 * account; notification-service tells the owner. Published only when money was held: a hold of
 * nothing has no event.
 *
 * <p>It names the disputed top-up by its Funding, amount and opening time, so the owner can tell
 * which payment it was. It carries no dispute id, reason or Shortfall: the owner isn't always the
 * one who disputed, and the message says nothing about who did.
 *
 * @param fundingId the disputed top-up's Funding, whose id is the top-up id
 * @param heldAmount a plain decimal string in the currency's scale, e.g. {@code "300.00"}
 *     (ADR-0004); positive
 * @param currency ISO 4217, e.g. {@code INR}, of both amounts
 * @param fundingAmount what the top-up brought in, in the same form
 * @param fundingOpenedAt when the top-up started, the instant its Activity item shows
 */
public record DisputeHoldPlaced(
        UUID fundingId,
        UUID walletId,
        UUID customerId,
        String heldAmount,
        String currency,
        String fundingAmount,
        Instant fundingOpenedAt) {

    public static final String TYPE = "flowpay.wallet.DisputeHoldPlaced";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.wallet.wallet";

    public static final int VERSION = 1;

    public DisputeHoldPlaced {
        Objects.requireNonNull(fundingId, "fundingId");
        Objects.requireNonNull(walletId, "walletId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(heldAmount, "heldAmount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(fundingAmount, "fundingAmount");
        Objects.requireNonNull(fundingOpenedAt, "fundingOpenedAt");
    }
}
