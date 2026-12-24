package io.github.technoflask.flowpay.contracts.events.wallet;

import java.util.Objects;
import java.util.UUID;

/**
 * Payload of {@code flowpay.wallet.FundingCompleted} v1, on topic {@code flowpay.wallet.wallet},
 * keyed by the Wallet id (also {@code ce_subject}), so a Wallet's events stay in order.
 * notification-service tells the owner the money arrived.
 *
 * <p>It carries no balance: a balance is the Wallet's state at one instant, and a consumer showing
 * it later (or out of order with a Transfer) would show a wrong number.
 *
 * @param amount a plain decimal string in the currency's scale, e.g. {@code "500.00"} (ADR-0004)
 * @param currency ISO 4217, e.g. {@code INR}
 */
public record FundingCompleted(
        UUID fundingId, UUID walletId, UUID customerId, String amount, String currency) {

    public static final String TYPE = "flowpay.wallet.FundingCompleted";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.wallet.wallet";

    public static final int VERSION = 1;

    public FundingCompleted {
        Objects.requireNonNull(fundingId, "fundingId");
        Objects.requireNonNull(walletId, "walletId");
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
    }
}
