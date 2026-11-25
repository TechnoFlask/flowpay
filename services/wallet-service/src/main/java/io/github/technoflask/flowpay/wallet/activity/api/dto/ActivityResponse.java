package io.github.technoflask.flowpay.wallet.activity.api.dto;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPage;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.wallet.api.dto.MoneyResponse;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One movement in the caller's Activity. Data only: the app writes the wording, and opens the
 * detail by {@code id} and {@code kind} ({@code GET /v1/transfers/{id}} for a Transfer, {@code GET
 * /v1/fundings/{id}} for a Funding).
 *
 * @param kind {@code TRANSFER} or {@code FUNDING} ({@code POT} joins in M3)
 * @param direction {@code IN} or {@code OUT} of the Wallet. Not the Transfer endpoint's {@code
 *     SENT}/{@code RECEIVED}: it covers every kind, and Funding is neither
 * @param amount always positive; {@code direction} gives the sign
 * @param status {@code PENDING} (a top-up in flight; it keeps its place when it settles), {@code
 *     COMPLETED}, {@code DECLINED}, or {@code CANCELLED} (an abandoned top-up, listed only with
 *     {@code include=cancelled}). Only a Funding is ever Pending or Cancelled
 * @param declineReason for a Declined movement, the code the caller may see; else null. A Transfer
 *     the caller sent: the sender's codes ({@code WALLET_SENDER_NOT_OPEN}, {@code
 *     WALLET_INSUFFICIENT_MAIN_BALANCE}, {@code WALLET_TRANSFER_MAXIMUM_EXCEEDED}, {@code
 *     WALLET_OUTFLOW_LIMIT_EXCEEDED}, {@code WALLET_RECIPIENT_CANNOT_RECEIVE}). A Funding: {@code
 *     WALLET_NOT_OPEN}, {@code WALLET_FUNDING_MAXIMUM_EXCEEDED}, {@code
 *     WALLET_FUNDING_LIMIT_EXCEEDED}, {@code WALLET_BALANCE_CAP_EXCEEDED}. A received Transfer is
 *     never Declined
 * @param counterpartyHandle for a Transfer, the other party's Handle when it was made; else null
 */
public record ActivityResponse(
        UUID id,
        String kind,
        String direction,
        MoneyResponse amount,
        String status,
        @Nullable String declineReason,
        @Nullable String counterpartyHandle,
        Instant occurredAt) {

    static ActivityResponse of(ActivityItem item) {
        Handle counterparty = item.counterpartyHandle();
        return new ActivityResponse(
                item.id(),
                item.kind().name(),
                item.direction().name(),
                MoneyResponse.of(item.amount()),
                item.status().name(),
                item.declineReason(),
                counterparty == null ? null : counterparty.value(),
                item.occurredAt());
    }

    /**
     * @param nextCursor pass it back as {@code cursor} for the next page; null on the last page. A
     *     cursor pages through what is older than the last item shown, so a movement dated a moment
     *     earlier but committed after the page was read (clock skew between instances, or a
     *     Transfer Maximum decline dated before the locks) is not on a later page. It is never
     *     lost: refreshing starts again without a cursor and shows it.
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
