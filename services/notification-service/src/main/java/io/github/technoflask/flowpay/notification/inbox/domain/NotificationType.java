package io.github.technoflask.flowpay.notification.inbox.domain;

/**
 * What a Notification is about: one per event type that notifies. Stored by name and checked by
 * {@code ck_notification_type}; a new type needs a migration extending that check.
 */
public enum NotificationType {
    KYC_VERIFIED,
    KYC_REJECTED,
    WALLET_PROVISIONED,
    FUNDING_COMPLETED,
    FUNDING_DECLINED,
    TOP_UP_REFUNDED,
    TRANSFER_SENT,
    TRANSFER_RECEIVED,
    TRANSFER_DECLINED,
    DISPUTE_HOLD_PLACED,
    DISPUTE_HOLD_RELEASED,
    DISPUTE_HOLD_FORFEITED
}
