package io.github.technoflask.flowpay.wallet.activity.api.dto;

import io.github.technoflask.flowpay.wallet.activity.api.ActivityCursor;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem.Direction;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem.HoldStatus;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem.Kind;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem.MovementStatus;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem.Status;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPage;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.shared.api.MoneyResponse;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One movement in the caller's Activity. Data only: the app writes the wording, and opens the
 * detail by {@code id} and {@code kind} ({@code GET /v1/transfers/{id}} for a Transfer, {@code GET
 * /v1/fundings/{id}} for a Funding). A dispute hold has no endpoint of its own: the app opens the
 * disputed top-up by {@code fundingId}.
 *
 * @param kind {@code TRANSFER}, {@code FUNDING} or {@code DISPUTE_HOLD}. A dispute hold is up to
 *     two items: the money held (OUT, at the instant it was held), and, if the dispute was won, the
 *     money coming back (IN, {@code COMPLETED}). A hold of nothing, when the Customer had already
 *     spent it, is not listed
 * @param direction {@code IN} or {@code OUT} of the Wallet. Not the Transfer endpoint's {@code
 *     SENT}/{@code RECEIVED}: it covers every kind, and Funding is neither
 * @param amount always positive; {@code direction} gives the sign
 * @param status {@code PENDING} (a top-up in flight; it keeps its place when it settles), {@code
 *     COMPLETED}, {@code DECLINED}, or {@code CANCELLED} (an abandoned top-up, listed only with
 *     {@code include=cancelled}). Only a Funding is ever Pending or Cancelled. A dispute hold's OUT
 *     item is {@code HELD} while the dispute is open, then {@code RELEASED} (won; its IN item
 *     brings the money back) or {@code LOST} (the money went back to the card); it keeps its place
 * @param declineReason for a Declined movement, the code the caller may see; else null. A Transfer
 *     the caller sent: the sender's codes ({@code WALLET_SENDER_NOT_OPEN}, {@code
 *     WALLET_INSUFFICIENT_MAIN_BALANCE}, {@code WALLET_TRANSFER_MAXIMUM_EXCEEDED}, {@code
 *     WALLET_OUTFLOW_LIMIT_EXCEEDED}, {@code WALLET_RECIPIENT_CANNOT_RECEIVE}). A Funding: {@code
 *     WALLET_NOT_OPEN}, {@code WALLET_FUNDING_MAXIMUM_EXCEEDED}, {@code
 *     WALLET_FUNDING_LIMIT_EXCEEDED}, {@code WALLET_BALANCE_CAP_EXCEEDED}. A received Transfer is
 *     never Declined
 * @param counterpartyHandle for a Transfer, the other party's Handle when it was made; else null
 * @param note the note on a Transfer, or null
 * @param fundingId for a dispute hold, the disputed top-up's Funding; else null
 */
public record ActivityResponse(
        UUID id,
        String kind,
        String direction,
        MoneyResponse amount,
        String status,
        @Nullable String declineReason,
        @Nullable String counterpartyHandle,
        @Nullable String note,
        Instant occurredAt,
        @Nullable UUID fundingId) {

    static ActivityResponse of(ActivityItem item) {
        Handle counterparty = item.counterpartyHandle();
        return new ActivityResponse(
                item.id(),
                kind(item.kind()),
                direction(item.direction()),
                MoneyResponse.of(item.amount()),
                status(item.status()),
                item.declineReason(),
                counterparty == null ? null : counterparty.value(),
                item.note(),
                item.occurredAt(),
                item.fundingId());
    }

    // The API's strings, spelled out: renaming a Java constant never changes the API, and a new
    // constant breaks the build here until it is given one.

    private static String kind(Kind kind) {
        return switch (kind) {
            case TRANSFER -> "TRANSFER";
            case FUNDING -> "FUNDING";
            case DISPUTE_HOLD -> "DISPUTE_HOLD";
        };
    }

    private static String direction(Direction direction) {
        return switch (direction) {
            case IN -> "IN";
            case OUT -> "OUT";
        };
    }

    private static String status(Status status) {
        return switch (status) {
            case MovementStatus movement ->
                    switch (movement) {
                        case PENDING -> "PENDING";
                        case COMPLETED -> "COMPLETED";
                        case DECLINED -> "DECLINED";
                        case CANCELLED -> "CANCELLED";
                    };
            case HoldStatus hold ->
                    switch (hold) {
                        case HELD -> "HELD";
                        case RELEASED -> "RELEASED";
                        case LOST -> "LOST";
                    };
        };
    }

    /**
     * @param nextCursor pass it back as {@code cursor} for the next page; null on the last page. A
     *     cursor pages through what is older than the last item shown, so a movement dated a moment
     *     earlier but committed after the page was read (clock skew between instances) is not on a
     *     later page. It is never lost: refreshing starts again without a cursor and shows it.
     */
    public record Page(List<ActivityResponse> items, @Nullable String nextCursor) {

        public static Page of(ActivityPage page) {
            ActivityPosition next = page.next();
            return new Page(
                    page.items().stream().map(ActivityResponse::of).toList(),
                    next == null ? null : ActivityCursor.encode(next));
        }
    }
}
