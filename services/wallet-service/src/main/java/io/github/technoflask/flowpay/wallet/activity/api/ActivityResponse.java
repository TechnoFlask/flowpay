package io.github.technoflask.flowpay.wallet.activity.api;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPage;
import io.github.technoflask.flowpay.wallet.wallet.api.MoneyResponse;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * One movement in the caller's Activity. Data only: the app writes the wording, and opens the
 * detail by {@code id} and {@code kind} ({@code GET /v1/transfers/{id}} for a Transfer).
 *
 * @param kind {@code TRANSFER} or {@code FUNDING} ({@code POT} joins in M3)
 * @param direction {@code IN} or {@code OUT} of the Wallet. Not the Transfer endpoint's {@code
 *     SENT}/{@code RECEIVED}: it covers every kind, and Funding is neither
 * @param amount always positive; {@code direction} gives the sign
 * @param status {@code COMPLETED} or {@code DECLINED}
 * @param declineReason for a Declined movement, the code the caller may see; else null. A Transfer
 *     the caller sent: the sender's codes ({@code WALLET_SENDER_NOT_OPEN}, {@code
 *     WALLET_INSUFFICIENT_MAIN_BALANCE}, {@code WALLET_TRANSFER_MAXIMUM_EXCEEDED}, {@code
 *     WALLET_OUTFLOW_LIMIT_EXCEEDED}, {@code WALLET_RECIPIENT_CANNOT_RECEIVE}). A Funding: {@code
 *     WALLET_NOT_OPEN}, {@code WALLET_BALANCE_CAP_EXCEEDED}. A received Transfer is never Declined
 * @param counterpartyHandle for a Transfer, the other party's Handle when it was made; else null
 */
record ActivityResponse(
        UUID id,
        String kind,
        String direction,
        MoneyResponse amount,
        String status,
        String declineReason,
        String counterpartyHandle,
        Instant occurredAt) {

    static ActivityResponse of(ActivityItem item) {
        return new ActivityResponse(
                item.id(),
                item.kind().name(),
                item.direction().name(),
                MoneyResponse.of(item.amount()),
                item.status().name(),
                item.declineReason(),
                item.counterpartyHandle() == null ? null : item.counterpartyHandle().value(),
                item.occurredAt());
    }

    /**
     * @param nextCursor pass it back as {@code cursor} for the next page; null on the last page. A
     *     cursor pages through what is older than the last item shown, so a movement dated a moment
     *     earlier but committed after the page was read (clock skew between instances, or a
     *     Transfer Maximum decline dated before the locks) is not on a later page. It is never
     *     lost: refreshing starts again without a cursor and shows it.
     */
    record Page(List<ActivityResponse> items, String nextCursor) {

        static Page of(ActivityPage page) {
            return new Page(
                    page.items().stream().map(ActivityResponse::of).toList(),
                    page.next() == null ? null : ActivityCursor.encode(page.next()));
        }
    }
}
