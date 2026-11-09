package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.notification.inbox.domain.Notification;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * One Notification in the Inbox.
 *
 * @param readAt {@code null} while unread
 */
record NotificationResponse(
        UUID id, String type, String body, OffsetDateTime occurredAt, OffsetDateTime readAt) {

    static NotificationResponse of(Notification notification) {
        return new NotificationResponse(
                notification.id(),
                notification.type().name(),
                notification.body(),
                notification.occurredAt(),
                notification.readAt());
    }

    /**
     * A page of the Inbox, newest first.
     *
     * @param nextCursor pass as {@code cursor} for the next page; {@code null} on the last page
     */
    record Page(List<NotificationResponse> items, UUID nextCursor) {}
}
