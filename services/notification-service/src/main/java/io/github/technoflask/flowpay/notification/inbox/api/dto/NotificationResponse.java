package io.github.technoflask.flowpay.notification.inbox.api.dto;

import io.github.technoflask.flowpay.notification.inbox.domain.Notification;
import io.github.technoflask.flowpay.notification.inbox.usecase.ListNotifications;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One Notification in the Inbox. Times are {@link Instant}s, so they serialise as UTC ({@code …Z})
 * whatever the server's time zone, as in every FlowPay API.
 *
 * @param readAt {@code null} while unread
 */
public record NotificationResponse(
        UUID id, String type, String body, Instant occurredAt, @Nullable Instant readAt) {

    public static NotificationResponse of(Notification notification) {
        return new NotificationResponse(
                notification.id(),
                notification.type().name(),
                notification.body(),
                notification.occurredAt().toInstant(),
                instant(notification.readAt()));
    }

    private static @Nullable Instant instant(@Nullable OffsetDateTime time) {
        return time == null ? null : time.toInstant();
    }

    /**
     * A page of the Inbox, newest first.
     *
     * @param nextCursor pass as {@code cursor} for the next page; {@code null} on the last page
     */
    public record Page(List<NotificationResponse> items, @Nullable UUID nextCursor) {

        public static Page of(ListNotifications.Page page) {
            return new Page(
                    page.items().stream().map(NotificationResponse::of).toList(),
                    page.nextCursor());
        }
    }
}
