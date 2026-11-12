package io.github.technoflask.flowpay.contracts.wallet;

import java.util.UUID;

/**
 * Payload of {@code flowpay.wallet.FundingDeclined} v1, on topic {@code flowpay.wallet.wallet},
 * keyed by the Wallet id (also {@code ce_subject}). notification-service tells the owner why the
 * money was not added (S-11.13).
 *
 * @param amount a plain decimal string in the currency's scale, e.g. {@code "500.00"} (ADR-0004)
 * @param currency ISO 4217, e.g. {@code INR}
 * @param reason {@code WALLET_BALANCE_CAP_EXCEEDED} or {@code WALLET_NOT_OPEN}; the owner may see
 *     it, a Funding has no counterparty. Consumers treat an unknown reason as a generic decline.
 */
public record FundingDeclined(
        UUID fundingId,
        UUID walletId,
        UUID customerId,
        String amount,
        String currency,
        String reason) {

    public static final String TYPE = "flowpay.wallet.FundingDeclined";
    public static final int VERSION = 1;
}
