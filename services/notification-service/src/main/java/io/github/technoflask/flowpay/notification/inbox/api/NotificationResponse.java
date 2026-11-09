package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.notification.inbox.domain.Notification;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * One Notification in the Inbox. Times are {@link Instant}s, so they serialise as UTC ({@code …Z})
 * whatever the server's time zone, as in every FlowPay API (I-2.4).
 *
 * @param readAt {@code null} while unread
 */
record NotificationResponse(UUID id, String type, String body, Instant occurredAt, Instant readAt) {

    static NotificationResponse of(Notification notification) {
        return new NotificationResponse(
                notification.id(),
                notification.type().name(),
                notification.body(),
                notification.occurredAt().toInstant(),
                instant(notification.readAt()));
    }

    private static Instant instant(OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    /**
     * A page of the Inbox, newest first.
     *
     * @param nextCursor pass as {@code cursor} for the next page; {@code null} on the last page
     */
    record Page(List<NotificationResponse> items, UUID nextCursor) {}
}
