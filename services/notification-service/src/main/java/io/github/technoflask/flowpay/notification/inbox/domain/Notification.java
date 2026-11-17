package io.github.technoflask.flowpay.notification.inbox.domain;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A Notification in a Customer's Inbox, as read back.
 *
 * @param id a UUIDv7, so ID order is creation order
 * @param readAt {@code null} while unread
 */
public record Notification(
        UUID id,
        NotificationType type,
        String body,
        OffsetDateTime occurredAt,
        @Nullable OffsetDateTime readAt) {}
