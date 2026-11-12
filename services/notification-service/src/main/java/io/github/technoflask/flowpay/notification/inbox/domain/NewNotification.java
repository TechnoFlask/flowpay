package io.github.technoflask.flowpay.notification.inbox.domain;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * A Notification about to be added to a Customer's Inbox, made from one event. Each factory renders
 * its event type's template.
 *
 * @param sourceEventId the CloudEvent {@code id}; with the recipient, it identifies the
 *     Notification across redeliveries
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

    public static NewNotification kycVerified(
            UUID sourceEventId, OffsetDateTime occurredAt, UUID customerId) {
        return new NewNotification(
                customerId,
                sourceEventId,
                NotificationType.KYC_VERIFIED,
                NotificationTemplates.kycVerified(),
                occurredAt);
    }

    public static NewNotification kycRejected(
            UUID sourceEventId, OffsetDateTime occurredAt, UUID customerId) {
        return new NewNotification(
                customerId,
                sourceEventId,
                NotificationType.KYC_REJECTED,
                NotificationTemplates.kycRejected(),
                occurredAt);
    }

    public static NewNotification walletProvisioned(
            UUID sourceEventId, OffsetDateTime occurredAt, UUID customerId, String handle) {
        Objects.requireNonNull(handle, "handle");
        return new NewNotification(
                customerId,
                sourceEventId,
                NotificationType.WALLET_PROVISIONED,
                NotificationTemplates.walletProvisioned(handle),
                occurredAt);
    }

    public static NewNotification fundingCompleted(
            UUID sourceEventId, OffsetDateTime occurredAt, UUID customerId, Amount amount) {
        Objects.requireNonNull(amount, "amount");
        return new NewNotification(
                customerId,
                sourceEventId,
                NotificationType.FUNDING_COMPLETED,
                NotificationTemplates.fundingCompleted(amount),
                occurredAt);
    }

    public static NewNotification fundingDeclined(
            UUID sourceEventId,
            OffsetDateTime occurredAt,
            UUID customerId,
            Amount amount,
            String reason) {
        Objects.requireNonNull(amount, "amount");
        return new NewNotification(
                customerId,
                sourceEventId,
                NotificationType.FUNDING_DECLINED,
                NotificationTemplates.fundingDeclined(amount, reason),
                occurredAt);
    }

    public static NewNotification transferSent(
            UUID sourceEventId,
            OffsetDateTime occurredAt,
            UUID senderCustomerId,
            Amount amount,
            String recipientHandle,
            String note) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(recipientHandle, "recipientHandle");
        return new NewNotification(
                senderCustomerId,
                sourceEventId,
                NotificationType.TRANSFER_SENT,
                NotificationTemplates.transferSent(amount, recipientHandle, note),
                occurredAt);
    }

    public static NewNotification transferReceived(
            UUID sourceEventId,
            OffsetDateTime occurredAt,
            UUID recipientCustomerId,
            Amount amount,
            String senderHandle,
            String note) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(senderHandle, "senderHandle");
        return new NewNotification(
                recipientCustomerId,
                sourceEventId,
                NotificationType.TRANSFER_RECEIVED,
                NotificationTemplates.transferReceived(amount, senderHandle, note),
                occurredAt);
    }

    /** Only ever to the sender: the recipient is never told about a declined incoming Transfer. */
    public static NewNotification transferDeclined(
            UUID sourceEventId,
            OffsetDateTime occurredAt,
            UUID senderCustomerId,
            Amount amount,
            String recipientHandle,
            String reason) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(recipientHandle, "recipientHandle");
        return new NewNotification(
                senderCustomerId,
                sourceEventId,
                NotificationType.TRANSFER_DECLINED,
                NotificationTemplates.transferDeclined(amount, recipientHandle, reason),
                occurredAt);
    }
}
