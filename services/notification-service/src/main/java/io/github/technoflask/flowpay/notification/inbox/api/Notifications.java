package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.notification.inbox.domain.NewNotification;
import io.github.technoflask.flowpay.notification.inbox.domain.NotificationTemplates;
import io.github.technoflask.flowpay.notification.inbox.domain.NotificationType;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.NonRetryableEventException;
import java.util.UUID;

/**
 * Reads a consumed event as the Notification it means: who is told, of what, and when it happened.
 * The wording is {@link NotificationTemplates}'.
 *
 * <p>Each throws {@link NonRetryableEventException} for an event with no {@code ce_time}: a
 * Notification says when its event happened.
 */
final class Notifications {

    private Notifications() {}

    static NewNotification kycVerified(ConsumedEvent<KycVerifiedPayload> event) {
        KycVerifiedPayload kyc = event.payload();
        return of(
                event,
                kyc.customerId(),
                NotificationType.KYC_VERIFIED,
                NotificationTemplates.kycVerified());
    }

    static NewNotification kycRejected(ConsumedEvent<KycRejectedPayload> event) {
        KycRejectedPayload kyc = event.payload();
        return of(
                event,
                kyc.customerId(),
                NotificationType.KYC_REJECTED,
                NotificationTemplates.kycRejected());
    }

    static NewNotification walletProvisioned(ConsumedEvent<WalletProvisionedPayload> event) {
        WalletProvisionedPayload wallet = event.payload();
        return of(
                event,
                wallet.customerId(),
                NotificationType.WALLET_PROVISIONED,
                NotificationTemplates.walletProvisioned(wallet.handle()));
    }

    static NewNotification fundingCompleted(ConsumedEvent<FundingCompletedPayload> event) {
        FundingCompletedPayload funding = event.payload();
        return of(
                event,
                funding.customerId(),
                NotificationType.FUNDING_COMPLETED,
                NotificationTemplates.fundingCompleted(funding.shown()));
    }

    static NewNotification fundingDeclined(ConsumedEvent<FundingDeclinedPayload> event) {
        FundingDeclinedPayload funding = event.payload();
        return of(
                event,
                funding.customerId(),
                NotificationType.FUNDING_DECLINED,
                NotificationTemplates.fundingDeclined(funding.shown(), funding.reason()));
    }

    static NewNotification topUpRefunded(ConsumedEvent<TopUpRefundedPayload> event) {
        TopUpRefundedPayload topUp = event.payload();
        return of(
                event,
                topUp.customerId(),
                NotificationType.TOP_UP_REFUNDED,
                NotificationTemplates.topUpRefunded(topUp.shown()));
    }

    /** A Completed Transfer, to its sender. */
    static NewNotification transferSent(ConsumedEvent<TransferCompletedPayload> event) {
        TransferCompletedPayload transfer = event.payload();
        return of(
                event,
                transfer.senderCustomerId(),
                NotificationType.TRANSFER_SENT,
                NotificationTemplates.transferSent(
                        transfer.shown(), transfer.recipientHandle(), transfer.note()));
    }

    /** A Completed Transfer, to its recipient. */
    static NewNotification transferReceived(ConsumedEvent<TransferCompletedPayload> event) {
        TransferCompletedPayload transfer = event.payload();
        return of(
                event,
                transfer.recipientCustomerId(),
                NotificationType.TRANSFER_RECEIVED,
                NotificationTemplates.transferReceived(
                        transfer.shown(), transfer.senderHandle(), transfer.note()));
    }

    /** Only ever to the sender: the recipient never knew a Declined Transfer was tried. */
    static NewNotification transferDeclined(ConsumedEvent<TransferDeclinedPayload> event) {
        TransferDeclinedPayload transfer = event.payload();
        return of(
                event,
                transfer.senderCustomerId(),
                NotificationType.TRANSFER_DECLINED,
                NotificationTemplates.transferDeclined(
                        transfer.shown(), transfer.recipientHandle(), transfer.reason()));
    }

    static NewNotification disputeHoldPlaced(ConsumedEvent<DisputeHoldPayload> event) {
        DisputeHoldPayload hold = event.payload();
        return of(
                event,
                hold.customerId(),
                NotificationType.DISPUTE_HOLD_PLACED,
                NotificationTemplates.disputeHoldPlaced(
                        hold.held(), hold.topUp(), hold.fundingOpenedAt()));
    }

    static NewNotification disputeHoldReleased(ConsumedEvent<DisputeHoldPayload> event) {
        DisputeHoldPayload hold = event.payload();
        return of(
                event,
                hold.customerId(),
                NotificationType.DISPUTE_HOLD_RELEASED,
                NotificationTemplates.disputeHoldReleased(
                        hold.held(), hold.topUp(), hold.fundingOpenedAt()));
    }

    static NewNotification disputeHoldForfeited(ConsumedEvent<DisputeHoldPayload> event) {
        DisputeHoldPayload hold = event.payload();
        return of(
                event,
                hold.customerId(),
                NotificationType.DISPUTE_HOLD_FORFEITED,
                NotificationTemplates.disputeHoldForfeited(
                        hold.held(), hold.topUp(), hold.fundingOpenedAt()));
    }

    private static NewNotification of(
            ConsumedEvent<?> event, UUID recipientCustomerId, NotificationType type, String body) {
        return new NewNotification(
                recipientCustomerId, event.id(), type, body, event.requiredTime());
    }
}
