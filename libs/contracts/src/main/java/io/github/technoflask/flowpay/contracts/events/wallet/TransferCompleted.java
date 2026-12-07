package io.github.technoflask.flowpay.contracts.events.wallet;

import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Payload of {@code flowpay.wallet.TransferCompleted} v1, on topic {@code flowpay.wallet.transfer},
 * keyed by the Transfer id (also {@code ce_subject}). A Transfer is decided once, so each key
 * carries exactly one event. notification-service tells the sender it was sent and the recipient it
 * arrived.
 *
 * <p>It carries no balance, like the Funding events: a Funding on {@code flowpay.wallet.wallet} and
 * a Transfer here may reach a consumer in either order, and "you sent ₹300" is true in both.
 *
 * @param senderHandle the sender's Handle when the Transfer was made
 * @param recipientHandle the recipient's Handle when the Transfer was made
 * @param amount a plain decimal string in the currency's scale, e.g. {@code "500.00"} (ADR-0004)
 * @param currency ISO 4217, e.g. {@code INR}
 * @param note the sender's note, at most 100 characters; null when there is none
 */
public record TransferCompleted(
        UUID transferId,
        UUID senderWalletId,
        UUID senderCustomerId,
        String senderHandle,
        UUID recipientWalletId,
        UUID recipientCustomerId,
        String recipientHandle,
        String amount,
        String currency,
        @Nullable String note) {

    public static final String TYPE = "flowpay.wallet.TransferCompleted";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.wallet.transfer";

    public static final int VERSION = 1;

    public TransferCompleted {
        Objects.requireNonNull(transferId, "transferId");
        Objects.requireNonNull(senderWalletId, "senderWalletId");
        Objects.requireNonNull(senderCustomerId, "senderCustomerId");
        Objects.requireNonNull(senderHandle, "senderHandle");
        Objects.requireNonNull(recipientWalletId, "recipientWalletId");
        Objects.requireNonNull(recipientCustomerId, "recipientCustomerId");
        Objects.requireNonNull(recipientHandle, "recipientHandle");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
    }
}
