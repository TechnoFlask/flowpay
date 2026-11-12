package io.github.technoflask.flowpay.wallet.transfer.domain;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Money moved from one Customer's Main Balance to another's: Completed, with the one Journal Entry
 * that moved it, or Declined, with its precise reason and no Journal Entry. Decided in one
 * transaction; there is no Pending. It names Wallets, never Ledger Accounts: a Transfer is Main
 * Balance to Main Balance by definition.
 *
 * <p>The constructor holds the rules of {@code transfer}'s CHECKs.
 *
 * @param declineReason set exactly when Declined; precise, so never shown to the sender as is (see
 *     {@link #senderDecline()})
 * @param limitValue the broken Limit's value at the time, set exactly for a Limit reason, so a
 *     later change to the Limit does not make the decline look wrong
 * @param note the sender's note, or null
 * @param journalEntryId set exactly when Completed
 */
public record Transfer(
        UUID id,
        UUID senderWalletId,
        UUID recipientWalletId,
        Money amount,
        TransferStatus status,
        TransferDeclineReason declineReason,
        Money limitValue,
        TransferNote note,
        UUID journalEntryId,
        Instant createdAt) {

    public Transfer {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(senderWalletId, "senderWalletId");
        Objects.requireNonNull(recipientWalletId, "recipientWalletId");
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
        boolean completed = status == TransferStatus.COMPLETED;
        if (completed != (journalEntryId != null) || completed == (declineReason != null)) {
            throw new IllegalArgumentException(
                    "A Completed Transfer has a Journal Entry and no reason; a Declined one has a"
                            + " reason and no Journal Entry");
        }
        // ck_transfer_limit_value
        if ((limitValue != null) != (declineReason != null && declineReason.isLimit())) {
            throw new IllegalArgumentException(
                    "A Transfer has a limit value exactly when a Limit declined it");
        }
        if (limitValue != null && limitValue.currency() != amount.currency()) {
            throw new IllegalArgumentException("The limit value is in the Transfer's currency");
        }
    }

    /** A Transfer whose Journal Entry has been posted; it has its identity before it is saved. */
    public static Transfer completed(
            UUID senderWalletId,
            UUID recipientWalletId,
            Money amount,
            TransferNote note,
            UUID journalEntryId,
            Instant now) {
        return new Transfer(
                UuidV7.generate(),
                senderWalletId,
                recipientWalletId,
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
            UUID senderWalletId,
            UUID recipientWalletId,
            Money amount,
            TransferNote note,
            TransferChecks.Decline decline,
            Instant now) {
        return new Transfer(
                UuidV7.generate(),
                senderWalletId,
                recipientWalletId,
                amount,
                TransferStatus.DECLINED,
                decline.reason(),
                decline.limitValue(),
                note,
                null,
                now);
    }

    /** The decline as the sender may see it; empty for a Completed Transfer. */
    public Optional<SenderDecline> senderDecline() {
        return declineReason == null
                ? Optional.empty()
                : Optional.of(SenderDecline.of(declineReason, limitValue));
    }
}
