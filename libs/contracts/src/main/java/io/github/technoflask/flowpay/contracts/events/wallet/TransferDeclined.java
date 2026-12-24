package io.github.technoflask.flowpay.contracts.events.wallet;

import java.util.Objects;
import java.util.UUID;

/**
 * Payload of {@code flowpay.wallet.TransferDeclined} v1, on topic {@code flowpay.wallet.transfer},
 * keyed by the Transfer id (also {@code ce_subject}). notification-service tells the sender why it
 * was not sent. The recipient is never told: it carries nothing about them but the Handle the
 * sender used.
 *
 * @param amount a plain decimal string in the currency's scale, e.g. {@code "500.00"} (ADR-0004)
 * @param currency ISO 4217, e.g. {@code INR}
 * @param reason the reason as the sender may see it: {@code WALLET_INSUFFICIENT_MAIN_BALANCE},
 *     {@code WALLET_TRANSFER_MAXIMUM_EXCEEDED}, {@code WALLET_OUTFLOW_LIMIT_EXCEEDED}, {@code
 *     WALLET_SENDER_NOT_OPEN} or {@code WALLET_RECIPIENT_CANNOT_RECEIVE}, which stands for every
 *     reason on the recipient's side. Never the precise recipient-side reason. Consumers treat an
 *     unknown reason as a generic decline.
 */
public record TransferDeclined(
        UUID transferId,
        UUID senderWalletId,
        UUID senderCustomerId,
        String recipientHandle,
        String amount,
        String currency,
        String reason) {

    public static final String TYPE = "flowpay.wallet.TransferDeclined";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.wallet.transfer";

    public static final int VERSION = 1;

    public TransferDeclined {
        Objects.requireNonNull(transferId, "transferId");
        Objects.requireNonNull(senderWalletId, "senderWalletId");
        Objects.requireNonNull(senderCustomerId, "senderCustomerId");
        Objects.requireNonNull(recipientHandle, "recipientHandle");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(reason, "reason");
    }
}
