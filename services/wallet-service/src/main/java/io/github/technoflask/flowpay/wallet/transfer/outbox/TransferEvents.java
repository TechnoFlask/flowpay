package io.github.technoflask.flowpay.wallet.transfer.outbox;

import io.github.technoflask.flowpay.contracts.events.wallet.TransferCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.TransferDeclined;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * A recorded Transfer as the event other services read (ADR-0011): the mapping from the domain to
 * the published contract, kept out of the use case so it reads as its decision only.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TransferEvents {

    /**
     * Transfer events go on {@code flowpay.wallet.transfer}, keyed by the Transfer: a Transfer has
     * two Wallets, so it is its own aggregate, not either Wallet's.
     */
    static final String AGGREGATE_TYPE = "transfer";

    /** Both parties learn of it: the sender that it went, the recipient that it arrived. */
    public static OutboxEvent completed(Transfer transfer, Wallet sender, Wallet recipient) {
        TransferCompleted payload =
                new TransferCompleted(
                        transfer.id(),
                        sender.id(),
                        sender.customerId(),
                        transfer.senderHandle().value(),
                        recipient.id(),
                        recipient.customerId(),
                        transfer.recipientHandle().value(),
                        transfer.amount().toPlainString(),
                        transfer.amount().currency().name(),
                        noteText(transfer));
        return new OutboxEvent(
                AGGREGATE_TYPE,
                transfer.id(),
                TransferCompleted.TYPE,
                TransferCompleted.VERSION,
                payload);
    }

    /**
     * Only the sender learns of it, and only the reason they may see: the event carries nothing
     * about the recipient a sender could not be told.
     */
    public static OutboxEvent declined(Transfer transfer, Wallet sender, SenderDecline shown) {
        TransferDeclined payload =
                new TransferDeclined(
                        transfer.id(),
                        sender.id(),
                        sender.customerId(),
                        transfer.recipientHandle().value(),
                        transfer.amount().toPlainString(),
                        transfer.amount().currency().name(),
                        shown.reason().code());
        return new OutboxEvent(
                AGGREGATE_TYPE,
                transfer.id(),
                TransferDeclined.TYPE,
                TransferDeclined.VERSION,
                payload);
    }

    /** The note's text, or null: the contract carries no note as an absent field. */
    private static @Nullable String noteText(Transfer transfer) {
        TransferNote note = transfer.note();
        return note == null ? null : note.value();
    }
}
