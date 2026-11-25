package io.github.technoflask.flowpay.wallet.activity.domain;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One money movement in a Wallet's Activity, as its owner may see it. The list shows what happened;
 * the detail (the note, a broken Limit's value) is at the movement's own endpoint, found by {@code
 * id} and {@code kind}.
 *
 * <p>Sources build items through the factories, which fix the kind and direction each movement has;
 * the constructor checks what holds for every item.
 *
 * @param id the movement's own ID (a Transfer's, a Funding's; for a dispute hold, the Journal Entry
 *     that moved the money, since the hold itself is keyed by Stripe's dispute id)
 * @param amount always positive; {@code direction} says which way it went
 * @param declineReason for a Declined movement, the code this Wallet's owner may see (the source
 *     applies its own rule, e.g. a sender never learns the recipient's precise reason); null
 *     otherwise
 * @param counterpartyHandle the other party's Handle as it was when the movement was made; null for
 *     a movement without one (a Funding)
 * @param occurredAt the instant the movement was decided; for a Funding, when it was opened, so a
 *     Pending one keeps its place in the list when it settles (S-18.11); for a dispute hold, when
 *     it was placed, so it keeps its place when the dispute is decided
 * @param fundingId the disputed top-up's Funding, which the owner can open to see which payment it
 *     was; set exactly for a {@link Kind#DISPUTE_HOLD} item, which has no endpoint of its own
 */
public record ActivityItem(
        UUID id,
        Kind kind,
        Direction direction,
        Money amount,
        Status status,
        @Nullable String declineReason,
        @Nullable Handle counterpartyHandle,
        Instant occurredAt,
        @Nullable UUID fundingId) {

    /** What moved the money. Pot movements join in M3. */
    public enum Kind {
        TRANSFER,
        FUNDING,
        /**
         * A dispute holding back a top-up's money: OUT when it is held, and IN again if the dispute
         * is won. A lost one moves nothing more; the hold item says {@code LOST}.
         */
        DISPUTE_HOLD
    }

    /** Into the Wallet or out of it. */
    public enum Direction {
        IN,
        OUT
    }

    /**
     * Where the movement stands: {@code PENDING} until it settles (a top-up in flight), then {@code
     * COMPLETED} if money moved, {@code DECLINED} if it was refused and recorded, or {@code
     * CANCELLED} if it was abandoned and no money moved. Only a Funding is ever Pending or
     * Cancelled.
     *
     * <p>A dispute hold's own item has its own three, since its money has already left the Main
     * Balance: {@code HELD} while the dispute is open, then {@code RELEASED} if it was won (an IN
     * item, {@code COMPLETED}, brings the money back) or {@code LOST} if it was not.
     */
    public enum Status {
        PENDING,
        COMPLETED,
        DECLINED,
        CANCELLED,
        HELD,
        RELEASED,
        LOST;

        /** Only a dispute hold's item is ever in one of these. */
        public boolean isHoldOutcome() {
            return this == HELD || this == RELEASED || this == LOST;
        }
    }

    public ActivityItem {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(occurredAt, "occurredAt");
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("An Activity amount is positive: " + amount);
        }
        if ((status == Status.DECLINED) != (declineReason != null)) {
            throw new IllegalArgumentException("A decline reason goes with DECLINED, and only it");
        }
        boolean hold = kind == Kind.DISPUTE_HOLD;
        if (hold != (fundingId != null)) {
            throw new IllegalArgumentException("A Funding id goes with DISPUTE_HOLD, and only it");
        }
        if (status.isHoldOutcome() && !(hold && direction == Direction.OUT)) {
            throw new IllegalArgumentException(status + " is a dispute hold's own status");
        }
    }

    /**
     * A Transfer the Wallet sent, Completed or Declined.
     *
     * @param shownReason the decline as its sender may see it, or null when Completed
     */
    public static ActivityItem sent(
            UUID id,
            Money amount,
            Status status,
            @Nullable String shownReason,
            Handle recipientHandle,
            Instant occurredAt) {
        return new ActivityItem(
                id,
                Kind.TRANSFER,
                Direction.OUT,
                amount,
                status,
                shownReason,
                Objects.requireNonNull(recipientHandle, "recipientHandle"),
                occurredAt,
                null);
    }

    /** A Transfer the Wallet received: always Completed, since a recipient never sees another. */
    public static ActivityItem received(
            UUID id, Money amount, Handle senderHandle, Instant occurredAt) {
        return new ActivityItem(
                id,
                Kind.TRANSFER,
                Direction.IN,
                amount,
                Status.COMPLETED,
                null,
                Objects.requireNonNull(senderHandle, "senderHandle"),
                occurredAt,
                null);
    }

    /**
     * A Funding into the Wallet, in any status. It has no counterparty.
     *
     * @param reason the decline, the owner's own to see; null unless Declined
     */
    public static ActivityItem funding(
            UUID id, Money amount, Status status, @Nullable String reason, Instant occurredAt) {
        return new ActivityItem(
                id, Kind.FUNDING, Direction.IN, amount, status, reason, null, occurredAt, null);
    }

    /**
     * Money a dispute held back from the Main Balance. It keeps its place at the instant it was
     * held; its status follows the dispute.
     *
     * @param status {@code HELD}, {@code RELEASED} or {@code LOST}
     */
    public static ActivityItem disputeHold(
            UUID id, Money amount, Status status, UUID fundingId, Instant occurredAt) {
        if (!status.isHoldOutcome()) {
            throw new IllegalArgumentException("A dispute hold is HELD, RELEASED or LOST");
        }
        return new ActivityItem(
                id,
                Kind.DISPUTE_HOLD,
                Direction.OUT,
                amount,
                status,
                null,
                null,
                occurredAt,
                Objects.requireNonNull(fundingId, "fundingId"));
    }

    /** A won dispute's held money coming back to the Main Balance, at the instant it did. */
    public static ActivityItem disputeRelease(
            UUID id, Money amount, UUID fundingId, Instant occurredAt) {
        return new ActivityItem(
                id,
                Kind.DISPUTE_HOLD,
                Direction.IN,
                amount,
                Status.COMPLETED,
                null,
                null,
                occurredAt,
                Objects.requireNonNull(fundingId, "fundingId"));
    }

    public ActivityPosition position() {
        return new ActivityPosition(occurredAt, id);
    }
}
