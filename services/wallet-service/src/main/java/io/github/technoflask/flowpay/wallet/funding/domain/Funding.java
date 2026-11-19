package io.github.technoflask.flowpay.wallet.funding.domain;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Money entering a Wallet from outside FlowPay: Completed, with the Journal Entry that moved it
 * from Funding Clearing to the Main Balance, or Declined, with its reason and no Journal Entry.
 * Decided in one transaction; there is no Pending. Never a Transfer.
 *
 * <p>The constructor holds the rules of {@code funding}'s CHECKs.
 *
 * @param declineReason set exactly when Declined
 * @param limitValue the broken Limit's value at the time, set exactly for {@code
 *     WALLET_BALANCE_CAP_EXCEEDED}, so a later change to the Limit does not make the decline look
 *     wrong
 * @param journalEntryId set exactly when Completed
 */
public record Funding(
        UUID id,
        UUID walletId,
        Money amount,
        FundingStatus status,
        @Nullable FundingDeclineReason declineReason,
        @Nullable Money limitValue,
        @Nullable UUID journalEntryId,
        Instant createdAt) {

    public Funding {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(walletId, "walletId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt");
        // ck_funding_amount_positive
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("A Funding adds money; its amount is positive");
        }
        // ck_funding_outcome
        boolean completed = status == FundingStatus.COMPLETED;
        if (completed != (journalEntryId != null) || completed == (declineReason != null)) {
            throw new IllegalArgumentException(
                    "A Completed Funding has a Journal Entry and no reason; a Declined one has a"
                            + " reason and no Journal Entry");
        }
        // ck_funding_limit_value
        if ((limitValue != null)
                != (declineReason == FundingDeclineReason.WALLET_BALANCE_CAP_EXCEEDED)) {
            throw new IllegalArgumentException(
                    "A Funding has a limit value exactly when the Balance Cap declined it");
        }
        if (limitValue != null && limitValue.currency() != amount.currency()) {
            throw new IllegalArgumentException("The limit value is in the Funding's currency");
        }
    }

    /**
     * The reason of a Funding known to be Declined.
     *
     * @throws IllegalStateException if it is Completed
     */
    public FundingDeclineReason requireDeclineReason() {
        if (declineReason == null) {
            throw new IllegalStateException("Funding " + id + " is not Declined");
        }
        return declineReason;
    }

    /** A Funding whose Journal Entry has been posted; it has its identity before it is saved. */
    public static Funding completed(UUID walletId, Money amount, UUID journalEntryId, Instant now) {
        return new Funding(
                UuidV7.generate(),
                walletId,
                amount,
                FundingStatus.COMPLETED,
                null,
                null,
                Objects.requireNonNull(journalEntryId, "journalEntryId"),
                now);
    }

    /**
     * A Funding refused for the reason; no money moved.
     *
     * @param limitValue the Balance Cap's value for {@code WALLET_BALANCE_CAP_EXCEEDED}, else null
     */
    public static Funding declined(
            UUID walletId,
            Money amount,
            FundingDeclineReason reason,
            @Nullable Money limitValue,
            Instant now) {
        return new Funding(
                UuidV7.generate(),
                walletId,
                amount,
                FundingStatus.DECLINED,
                Objects.requireNonNull(reason, "reason"),
                limitValue,
                null,
                now);
    }
}
