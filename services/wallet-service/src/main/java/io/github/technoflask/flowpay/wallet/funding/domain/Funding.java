package io.github.technoflask.flowpay.wallet.funding.domain;

import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Money entering a Wallet from outside FlowPay, through a top-up. Opened PENDING, which reserves
 * Funding Limit and Balance Cap headroom; then settles once: Completed, with the Journal Entry that
 * moved it from Funding Clearing to the Main Balance; Declined, with its reason and no Journal
 * Entry; or Cancelled, when the top-up was abandoned and no money moved. Open Funding may also
 * decline at once, so a Funding can be born Declined. Never a Transfer.
 *
 * <p>The constructor holds the rules of {@code funding}'s CHECKs. Transitions return a new value;
 * only a Pending Funding has any.
 *
 * @param id the top-up id from payment-service, which keys the Funding so a retried activity finds
 *     it instead of opening a second one
 * @param declineReason set exactly when Declined
 * @param limitValue the refusing Limit's value at the time, set exactly for a Limit decline (see
 *     {@link FundingDeclineReason#isLimit()}), so a later change to the Limit does not make the
 *     decline look wrong
 * @param journalEntryId set exactly when Completed
 * @param settledAt when it left Pending; null exactly while Pending
 */
public record Funding(
        UUID id,
        UUID walletId,
        Money amount,
        FundingStatus status,
        @Nullable FundingDeclineReason declineReason,
        @Nullable Money limitValue,
        @Nullable UUID journalEntryId,
        Instant createdAt,
        @Nullable Instant settledAt) {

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
        if ((status == FundingStatus.COMPLETED) != (journalEntryId != null)
                || (status == FundingStatus.DECLINED) != (declineReason != null)) {
            throw new IllegalArgumentException(
                    "Only a Completed Funding has a Journal Entry, and only a Declined one has a"
                            + " reason");
        }
        // ck_funding_limit_value
        if ((limitValue != null) != (declineReason != null && declineReason.isLimit())) {
            throw new IllegalArgumentException(
                    "A Funding has a limit value exactly when a Limit declined it");
        }
        if (limitValue != null && limitValue.currency() != amount.currency()) {
            throw new IllegalArgumentException("The limit value is in the Funding's currency");
        }
        // ck_funding_settled_at
        if ((status == FundingStatus.PENDING) != (settledAt == null)) {
            throw new IllegalArgumentException(
                    "A Funding has a settled time exactly when it is no longer Pending");
        }
    }

    /** A top-up's Funding, admitted by Open Funding: it holds its reservation until it settles. */
    public static Funding pending(UUID topUpId, UUID walletId, Money amount, Instant now) {
        return new Funding(
                topUpId, walletId, amount, FundingStatus.PENDING, null, null, null, now, null);
    }

    /**
     * A top-up's Funding refused by Open Funding; stored so a retry returns the same answer.
     *
     * @param limitValue the refusing Limit's value for a Limit decline, else null
     */
    public static Funding declinedAtOpening(
            UUID topUpId,
            UUID walletId,
            Money amount,
            FundingDeclineReason reason,
            @Nullable Money limitValue,
            Instant now) {
        return new Funding(
                topUpId,
                walletId,
                amount,
                FundingStatus.DECLINED,
                Objects.requireNonNull(reason, "reason"),
                limitValue,
                null,
                now,
                now);
    }

    public boolean isPending() {
        return status == FundingStatus.PENDING;
    }

    /** This Funding, Completed by the Journal Entry that moved its money. */
    public Funding complete(UUID journalEntryId, Instant now) {
        requirePending();
        return new Funding(
                id,
                walletId,
                amount,
                FundingStatus.COMPLETED,
                null,
                null,
                Objects.requireNonNull(journalEntryId, "journalEntryId"),
                createdAt,
                now);
    }

    /**
     * This Funding, Declined after it was opened; no money moved.
     *
     * @param limitValue the refusing Limit's value for a Limit decline, else null
     */
    public Funding decline(FundingDeclineReason reason, @Nullable Money limitValue, Instant now) {
        requirePending();
        return new Funding(
                id,
                walletId,
                amount,
                FundingStatus.DECLINED,
                Objects.requireNonNull(reason, "reason"),
                limitValue,
                null,
                createdAt,
                now);
    }

    /** This Funding, Cancelled: its top-up was abandoned and no money moved. */
    public Funding cancel(Instant now) {
        requirePending();
        return new Funding(
                id, walletId, amount, FundingStatus.CANCELLED, null, null, null, createdAt, now);
    }

    /**
     * The reason of a Funding known to be Declined.
     *
     * @throws IllegalStateException if it is not Declined
     */
    public FundingDeclineReason requireDeclineReason() {
        if (declineReason == null) {
            throw new IllegalStateException("Funding " + id + " is not Declined");
        }
        return declineReason;
    }

    private void requirePending() {
        if (!isPending()) {
            throw new IllegalStateException("Funding " + id + " is " + status + ", not Pending");
        }
    }
}
