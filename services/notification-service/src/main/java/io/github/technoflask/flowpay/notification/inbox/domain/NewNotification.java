package io.github.technoflask.flowpay.notification.inbox.domain;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * A Notification about to be added to a Customer's Inbox, made from one event.
 *
 * @param recipientCustomerId the Customer it tells
 * @param sourceEventId the CloudEvent {@code id}; with the recipient, it identifies the
 *     Notification across redeliveries
 * @param body the rendered template, stored as it is
 * @param occurredAt the event's {@code ce_time}: when what the Notification is about happened
 */
public record NewNotification(
        UUID recipientCustomerId,
        UUID sourceEventId,
        NotificationType type,
        String body,
        OffsetDateTime occurredAt) {

    public NewNotification {
        Objects.requireNonNull(recipientCustomerId, "recipientCustomerId");
        Objects.requireNonNull(sourceEventId, "sourceEventId");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(occurredAt, "occurredAt");
    }
}
