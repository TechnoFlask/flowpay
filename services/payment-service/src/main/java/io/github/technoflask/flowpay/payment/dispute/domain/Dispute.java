package io.github.technoflask.flowpay.payment.dispute.domain;

import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A Stripe dispute against a Top-up's charge (S-22.6). Keyed by Stripe's dispute id, which is also
 * its workflow's id.
 *
 * <p>Two rules make the record say how far the money has got, so a run that starts fresh (a late
 * webhook, or after a run died) knows what is left to do (S-22.4, S-22.6 amended):
 *
 * <ul>
 *   <li>The shortfall is null until the hold has run, then a number. A WON dispute with none had
 *       nothing held, so nothing is released.
 *   <li>WON and LOST are written after their money has moved. A new record is never LOST, since its
 *       forfeit hasn't run yet; it starts OPEN and moves to LOST once the forfeit is done.
 * </ul>
 *
 * <p>The constructor holds the rules of {@code dispute}'s CHECKs. Changes return a new value.
 *
 * @param reason Stripe's reason as sent, for the alert
 * @param evidenceDueBy Stripe's deadline for evidence; null when it gives none
 * @param shortfall what the hold couldn't cover; null until the hold has run
 * @param openedAt when Stripe opened the dispute
 * @param closedAt when a closed status was first recorded; null while not closed
 */
public record Dispute(
        String id,
        String paymentIntentId,
        UUID topUpId,
        Money amount,
        String reason,
        @Nullable Instant evidenceDueBy,
        @Nullable Money shortfall,
        DisputeStatus status,
        Instant openedAt,
        @Nullable Instant closedAt,
        Instant updatedAt) {

    private static final int MAX_TEXT = 255;

    public Dispute {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(paymentIntentId, "paymentIntentId");
        Objects.requireNonNull(topUpId, "topUpId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(openedAt, "openedAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        // ck_dispute_id, ck_dispute_reason
        requireLength(id, "A dispute id");
        requireLength(reason, "A dispute reason");
        // ck_dispute_amount
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("A disputed amount is positive");
        }
        // ck_dispute_shortfall (Money's compareTo refuses mixed currencies)
        if (shortfall != null && (shortfall.isNegative() || shortfall.compareTo(amount) > 0)) {
            throw new IllegalArgumentException(
                    "A shortfall of " + shortfall + " is outside zero to " + amount);
        }
        // ck_dispute_closed
        if (status.isClosed() != (closedAt != null)) {
            throw new IllegalArgumentException("A dispute has a closing time exactly when closed");
        }
        // ck_dispute_inquiry_shortfall
        if (shortfall != null && !mayBeHeld(status)) {
            throw new IllegalArgumentException("A " + status + " dispute was never held");
        }
    }

    /**
     * A dispute seen for the first time, in the status Stripe reports, except LOST (see the class
     * comment): its caller records it OPEN, runs the hold and the forfeit, then moves it to LOST.
     *
     * @throws IllegalArgumentException if {@code status} is LOST
     */
    public static Dispute open(
            String id,
            String paymentIntentId,
            UUID topUpId,
            Money amount,
            String reason,
            @Nullable Instant evidenceDueBy,
            DisputeStatus status,
            Instant openedAt,
            Instant now) {
        if (status == DisputeStatus.LOST) {
            throw new IllegalArgumentException(
                    "A new dispute is recorded OPEN, and LOST only after its forfeit");
        }
        return new Dispute(
                id,
                paymentIntentId,
                topUpId,
                amount,
                reason,
                evidenceDueBy,
                null,
                status,
                openedAt,
                status.isClosed() ? now : null,
                now);
    }

    /**
     * The dispute in {@code target}. The first closed status sets the closing time; a late win
     * keeps it.
     *
     * @throws IllegalStateException if the status table doesn't allow the move
     */
    public Dispute moveTo(DisputeStatus target, Instant now) {
        if (!status.canMoveTo(target)) {
            throw new IllegalStateException(
                    "Dispute " + id + " can't move from " + status + " to " + target);
        }
        Instant closed = closedAt != null || !target.isClosed() ? closedAt : now;
        return new Dispute(
                id,
                paymentIntentId,
                topUpId,
                amount,
                reason,
                evidenceDueBy,
                shortfall,
                target,
                openedAt,
                closed,
                now);
    }

    /**
     * The hold has run and held {@code held}: what it couldn't cover becomes the shortfall.
     *
     * @throws IllegalStateException if a hold was already recorded
     * @throws IllegalArgumentException if more was held than disputed, or in another currency
     */
    public Dispute held(Money held, Instant now) {
        if (shortfall != null) {
            throw new IllegalStateException("Dispute " + id + " already has its hold recorded");
        }
        return new Dispute(
                id,
                paymentIntentId,
                topUpId,
                amount,
                reason,
                evidenceDueBy,
                amount.minus(held),
                status,
                openedAt,
                closedAt,
                now);
    }

    /** The hold has run, so wallet-service has a hold to release or forfeit. */
    public boolean hasHold() {
        return shortfall != null;
    }

    /** INQUIRY never holds, and DROPPED only follows an inquiry. */
    private static boolean mayBeHeld(DisputeStatus status) {
        return status != DisputeStatus.INQUIRY && status != DisputeStatus.DROPPED;
    }

    private static void requireLength(String value, String what) {
        if (value.isEmpty() || value.length() > MAX_TEXT) {
            throw new IllegalArgumentException(what + " is 1 to " + MAX_TEXT + " characters");
        }
    }
}
