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
 * @param kind {@code TRANSFER} or {@code FUNDING}
 * @param direction {@code IN} or {@code OUT}
 * @param amount always positive; {@code direction} gives the sign
 * @param status {@code COMPLETED} or {@code DECLINED}
 * @param declineReason for a Declined movement, the reason the caller may see; else null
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
     * @param nextCursor pass it back as {@code cursor} for the next page; null on the last page
     */
    record Page(List<ActivityResponse> items, String nextCursor) {

        static Page of(ActivityPage page) {
            return new Page(
                    page.items().stream().map(ActivityResponse::of).toList(),
                    page.next() == null ? null : page.next().toCursor());
        }
    }
}
