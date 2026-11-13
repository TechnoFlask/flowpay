package io.github.technoflask.flowpay.wallet.activity.domain;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * One money movement in a Wallet's Activity, as its owner may see it. The list shows what happened;
 * the detail (the note, a broken Limit's value) is at the movement's own endpoint, found by {@code
 * id} and {@code kind}.
 *
 * @param id the movement's own ID (a Transfer's, a Funding's)
 * @param amount always positive; {@code direction} says which way it went
 * @param declineReason for a Declined movement, the reason as this Wallet's owner may see it (the
 *     source applies its own rule, e.g. a sender never learns the recipient's precise reason); null
 *     when Completed
 * @param counterpartyHandle the other party's Handle as it was when the movement was made; set
 *     exactly for a Transfer
 * @param occurredAt the instant the movement was decided
 */
public record ActivityItem(
        UUID id,
        Kind kind,
        Direction direction,
        Money amount,
        Status status,
        String declineReason,
        Handle counterpartyHandle,
        Instant occurredAt) {

    /** What moved the money. Pot movements join in M3. */
    public enum Kind {
        TRANSFER,
        FUNDING
    }

    /** Into the Wallet or out of it. */
    public enum Direction {
        IN,
        OUT
    }

    public enum Status {
        COMPLETED,
        DECLINED
    }

    public ActivityItem {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(direction, "direction");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(occurredAt, "occurredAt");
        if (amount.amount().signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive: " + amount);
        }
        if ((status == Status.DECLINED) != (declineReason != null)) {
            throw new IllegalArgumentException("a decline reason goes with DECLINED only");
        }
        if ((kind == Kind.TRANSFER) != (counterpartyHandle != null)) {
            throw new IllegalArgumentException("a counterparty Handle goes with a TRANSFER only");
        }
    }

    public ActivityPosition position() {
        return new ActivityPosition(occurredAt, id);
    }
}
