package io.github.technoflask.flowpay.wallet.dispute.domain;

import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Money a Stripe dispute holds back from a Wallet: moved from the Main Balance to the Disputed
 * account when the dispute opens, then released back or forfeited to Funding Clearing once it is
 * decided. Keyed by the dispute id, so a retried hold, release or forfeit finds it.
 *
 * <p>The hold is {@code min(disputed, Main Balance)} when it is placed, and never grows. It may be
 * zero, when the Customer had already spent the money: the hold still ran and is recorded, so a
 * retry does not measure again. A zero amount moves no money, so it has no Journal Entries.
 *
 * <p>The constructor holds the rules of {@code dispute_hold}'s CHECKs. Transitions return a new
 * value; only a HELD hold has any.
 *
 * @param fundingId the disputed top-up's Funding, whose id is the top-up id
 * @param heldAmount what was actually held, between zero and {@code disputedAmount}
 * @param holdJournalEntryId the movement in; null exactly when {@code heldAmount} is zero
 * @param resolutionJournalEntryId the movement out; null while HELD, or when nothing was held
 * @param resolvedAt null exactly while HELD
 */
public record DisputeHold(
        String disputeId,
        UUID fundingId,
        UUID walletId,
        Money disputedAmount,
        Money heldAmount,
        DisputeHoldStatus status,
        @Nullable UUID holdJournalEntryId,
        @Nullable UUID resolutionJournalEntryId,
        Instant heldAt,
        @Nullable Instant resolvedAt) {

    public DisputeHold {
        Objects.requireNonNull(disputeId, "disputeId");
        Objects.requireNonNull(fundingId, "fundingId");
        Objects.requireNonNull(walletId, "walletId");
        Objects.requireNonNull(disputedAmount, "disputedAmount");
        Objects.requireNonNull(heldAmount, "heldAmount");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(heldAt, "heldAt");
        checkedDisputeId(disputeId);
        // ck_dispute_hold_disputed_positive
        if (!disputedAmount.isPositive()) {
            throw new IllegalArgumentException("The disputed amount is positive");
        }
        // ck_dispute_hold_held_range (Money's compareTo refuses mixed currencies)
        if (heldAmount.isNegative() || heldAmount.compareTo(disputedAmount) > 0) {
            throw new IllegalArgumentException(
                    "Held " + heldAmount + " is outside zero to " + disputedAmount);
        }
        // ck_dispute_hold_hold_entry
        boolean heldMoney = !heldAmount.isZero();
        if (heldMoney && holdJournalEntryId == null) {
            throw new IllegalArgumentException("A hold that held money has a Journal Entry in");
        }
        if (!heldMoney && holdJournalEntryId != null) {
            throw new IllegalArgumentException("A hold of nothing has no Journal Entry in");
        }
        // ck_dispute_hold_resolution
        boolean held = status == DisputeHoldStatus.HELD;
        if (held && resolvedAt != null) {
            throw new IllegalArgumentException("A HELD hold is not resolved yet");
        }
        if (!held && resolvedAt == null) {
            throw new IllegalArgumentException("A resolved hold has a resolution time");
        }
        boolean movedOut = resolutionJournalEntryId != null;
        if (held && movedOut) {
            throw new IllegalArgumentException("A HELD hold has no Journal Entry out yet");
        }
        if (!held && heldMoney && !movedOut) {
            throw new IllegalArgumentException(
                    "A resolved hold that held money has a Journal Entry out");
        }
        if (!held && !heldMoney && movedOut) {
            throw new IllegalArgumentException("A resolved hold of nothing moves nothing out");
        }
    }

    /**
     * The dispute id, if it can key a hold ({@code ck_dispute_hold_dispute_id}): for reading a
     * request before anything runs.
     *
     * @throws IllegalArgumentException unless it is 1 to 255 characters
     */
    public static String checkedDisputeId(String disputeId) {
        if (disputeId.isEmpty() || disputeId.length() > 255) {
            throw new IllegalArgumentException("A dispute id is 1 to 255 characters");
        }
        return disputeId;
    }

    /**
     * A new HELD hold.
     *
     * @param held what {@link #amountFor} gave
     * @param journalEntryId the movement in, or null when {@code held} is zero
     */
    public static DisputeHold place(
            String disputeId,
            UUID fundingId,
            UUID walletId,
            Money disputed,
            Money held,
            @Nullable UUID journalEntryId,
            Instant now) {
        return new DisputeHold(
                disputeId,
                fundingId,
                walletId,
                disputed,
                held,
                DisputeHoldStatus.HELD,
                journalEntryId,
                null,
                now,
                null);
    }

    /** What a hold takes: the disputed amount, or the whole Main Balance if that is less. */
    public static Money amountFor(Money disputed, Money mainBalance) {
        return mainBalance.compareTo(disputed) < 0 ? mainBalance : disputed;
    }

    /** Whether the hold moved any money, and so whether its resolution moves any back out. */
    public boolean holdsMoney() {
        return !heldAmount.isZero();
    }

    /**
     * @param journalEntryId Disputed → Main Balance, or null when nothing was held
     * @throws IllegalStateException unless HELD
     */
    public DisputeHold release(@Nullable UUID journalEntryId, Instant now) {
        return resolve(DisputeHoldStatus.RELEASED, journalEntryId, now);
    }

    /**
     * @param journalEntryId Disputed → Funding Clearing, or null when nothing was held
     * @throws IllegalStateException unless HELD
     */
    public DisputeHold forfeit(@Nullable UUID journalEntryId, Instant now) {
        return resolve(DisputeHoldStatus.FORFEITED, journalEntryId, now);
    }

    private DisputeHold resolve(
            DisputeHoldStatus outcome, @Nullable UUID journalEntryId, Instant now) {
        if (status != DisputeHoldStatus.HELD) {
            throw new IllegalStateException("Dispute hold " + disputeId + " is already " + status);
        }
        return new DisputeHold(
                disputeId,
                fundingId,
                walletId,
                disputedAmount,
                heldAmount,
                outcome,
                holdJournalEntryId,
                journalEntryId,
                heldAt,
                now);
    }
}
