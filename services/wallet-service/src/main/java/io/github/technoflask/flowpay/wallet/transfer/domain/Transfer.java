package io.github.technoflask.flowpay.wallet.transfer.domain;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Money moved from one Customer's Main Balance to another's: Completed, with the one Journal Entry
 * that moved it, or Declined, with its precise reason and no Journal Entry. Decided in one
 * transaction; there is no Pending. It names Wallets, never Ledger Accounts: a Transfer is Main
 * Balance to Main Balance by definition. Each party is shown the other's Handle as it was then,
 * never a later one.
 *
 * <p>The constructor holds the rules of {@code transfer}'s CHECKs.
 *
 * @param declineReason set exactly when Declined; precise, so never shown to the sender as is (see
 *     {@link #senderDecline()})
 * @param limitValue the broken Limit's value at the time, set exactly for a Limit reason, so a
 *     later change to the Limit does not make the decline look wrong
 * @param senderHandle the sender's Handle when the Transfer was made
 * @param recipientHandle the recipient's Handle when the Transfer was made, the one it was sent to
 * @param note the sender's note, or null
 * @param journalEntryId set exactly when Completed
 */
public record Transfer(
        UUID id,
        UUID senderWalletId,
        UUID recipientWalletId,
        Handle senderHandle,
        Handle recipientHandle,
        Money amount,
        TransferStatus status,
        @Nullable TransferDeclineReason declineReason,
        @Nullable Money limitValue,
        @Nullable TransferNote note,
        @Nullable UUID journalEntryId,
        Instant createdAt) {

    public Transfer {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(senderWalletId, "senderWalletId");
        Objects.requireNonNull(recipientWalletId, "recipientWalletId");
        Objects.requireNonNull(senderHandle, "senderHandle");
        Objects.requireNonNull(recipientHandle, "recipientHandle");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        // ck_transfer_not_self
        if (senderWalletId.equals(recipientWalletId)) {
            throw new IllegalArgumentException("A Transfer goes to another Wallet");
        }
        // ck_transfer_amount_positive
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("A Transfer moves money; its amount is positive");
        }
        // ck_transfer_outcome
        if (status == TransferStatus.COMPLETED
                && (journalEntryId == null || declineReason != null)) {
            throw new IllegalArgumentException(
                    "A Completed Transfer has a Journal Entry and no decline reason");
        }
        if (status == TransferStatus.DECLINED
                && (journalEntryId != null || declineReason == null)) {
            throw new IllegalArgumentException(
                    "A Declined Transfer has a decline reason and no Journal Entry");
        }
        // ck_transfer_limit_value
        boolean declinedByLimit = declineReason != null && declineReason.isLimit();
        if (declinedByLimit && limitValue == null) {
            throw new IllegalArgumentException("A Transfer a Limit declined has the Limit's value");
        }
        if (!declinedByLimit && limitValue != null) {
            throw new IllegalArgumentException(
                    "Only a Transfer a Limit declined has a limit value");
        }
        if (limitValue != null && limitValue.currency() != amount.currency()) {
            throw new IllegalArgumentException("The limit value is in the Transfer's currency");
        }
    }

    /** The note as plain text, or null. */
    public @Nullable String noteText() {
        return note == null ? null : note.value();
    }

    /** A Transfer whose Journal Entry has been posted; it has its identity before it is saved. */
    public static Transfer completed(
            Wallet sender,
            Wallet recipient,
            Money amount,
            @Nullable TransferNote note,
            UUID journalEntryId,
            Instant now) {
        return new Transfer(
                UuidV7.generate(),
                sender.id(),
                recipient.id(),
                sender.handle(),
                recipient.handle(),
                amount,
                TransferStatus.COMPLETED,
                null,
                null,
                note,
                Objects.requireNonNull(journalEntryId, "journalEntryId"),
                now);
    }

    /** A Transfer refused for the decline's reason; no money moved. */
    public static Transfer declined(
            Wallet sender,
            Wallet recipient,
            Money amount,
            @Nullable TransferNote note,
            TransferDecline decline,
            Instant now) {
        return new Transfer(
                UuidV7.generate(),
                sender.id(),
                recipient.id(),
                sender.handle(),
                recipient.handle(),
                amount,
                TransferStatus.DECLINED,
                decline.reason(),
                decline.limitValue(),
                note,
                null,
                now);
    }

    public boolean isCompleted() {
        return status == TransferStatus.COMPLETED;
    }

    /** The precise decline; empty for a Completed Transfer. */
    private Optional<TransferDecline> decline() {
        return declineReason == null
                ? Optional.empty()
                : Optional.of(new TransferDecline(declineReason, limitValue));
    }

    /** The decline as the sender may see it; empty for a Completed Transfer. */
    public Optional<SenderDecline> senderDecline() {
        return decline().map(TransferDecline::shownToSender);
    }
}
