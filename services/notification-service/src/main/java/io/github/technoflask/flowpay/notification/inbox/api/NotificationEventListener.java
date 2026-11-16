package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.notification.inbox.api.ConsumedPayloads.FundingCompleted;
import io.github.technoflask.flowpay.notification.inbox.api.ConsumedPayloads.FundingDeclined;
import io.github.technoflask.flowpay.notification.inbox.api.ConsumedPayloads.KycRejected;
import io.github.technoflask.flowpay.notification.inbox.api.ConsumedPayloads.KycVerified;
import io.github.technoflask.flowpay.notification.inbox.api.ConsumedPayloads.TransferCompleted;
import io.github.technoflask.flowpay.notification.inbox.api.ConsumedPayloads.TransferDeclined;
import io.github.technoflask.flowpay.notification.inbox.api.ConsumedPayloads.WalletProvisioned;
import io.github.technoflask.flowpay.notification.inbox.domain.NewNotification;
import io.github.technoflask.flowpay.notification.inbox.usecase.NotifyCustomer;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import io.github.technoflask.flowpay.platform.events.NonRetryableEventException;
import java.time.OffsetDateTime;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Turns KYC and Wallet events (onboarding, Funding, Transfers) into Notifications, through the
 * platform's inbox: a redelivered event is skipped by {@code pk_inbox}, and other event types on
 * these topics are skipped (ADR-0011).
 *
 * <p>The constructor routes each event type to one {@code on…} method below; each method builds the
 * Notifications its event means.
 *
 * <p>Failures are retried in place, then sent to the DLT, by the platform's error handler. Ordering
 * does not matter here, so {@code @RetryableTopic} would also do; staying on the platform's handler
 * needs no retry topics.
 */
@Component
public class NotificationEventListener {

    static final String CONSUMER_GROUP = "notification-service.notify-customer";

    /** Every payload this listener reads is at version 1. */
    private static final int V1 = 1;

    private final NotifyCustomer notifyCustomer;
    private final EventDispatcher dispatcher;

    /** Hand-written: the dispatcher is built here from the routes, not injected. */
    public NotificationEventListener(EventDispatchers dispatchers, NotifyCustomer notifyCustomer) {
        this.notifyCustomer = notifyCustomer;
        this.dispatcher =
                dispatchers
                        .builder()
                        .on(
                                ConsumedPayloads.KYC_VERIFIED,
                                V1,
                                KycVerified.class,
                                this::onKycVerified)
                        .on(
                                ConsumedPayloads.KYC_REJECTED,
                                V1,
                                KycRejected.class,
                                this::onKycRejected)
                        .on(
                                ConsumedPayloads.WALLET_PROVISIONED,
                                V1,
                                WalletProvisioned.class,
                                this::onWalletProvisioned)
                        .on(
                                ConsumedPayloads.FUNDING_COMPLETED,
                                V1,
                                FundingCompleted.class,
                                this::onFundingCompleted)
                        .on(
                                ConsumedPayloads.FUNDING_DECLINED,
                                V1,
                                FundingDeclined.class,
                                this::onFundingDeclined)
                        .on(
                                ConsumedPayloads.TRANSFER_COMPLETED,
                                V1,
                                TransferCompleted.class,
                                this::onTransferCompleted)
                        .on(
                                ConsumedPayloads.TRANSFER_DECLINED,
                                V1,
                                TransferDeclined.class,
                                this::onTransferDeclined)
                        .build();
    }

    @KafkaListener(
            topics = {
                "flowpay.kyc.application",
                "flowpay.wallet.wallet",
                "flowpay.wallet.transfer"
            },
            groupId = CONSUMER_GROUP)
    public void onEvent(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record);
    }

    private void onKycVerified(ConsumedEvent<KycVerified> event) {
        notifyCustomer.notify(
                NewNotification.kycVerified(
                        event.id(), occurredAt(event), event.payload().customerId()));
    }

    private void onKycRejected(ConsumedEvent<KycRejected> event) {
        notifyCustomer.notify(
                NewNotification.kycRejected(
                        event.id(), occurredAt(event), event.payload().customerId()));
    }

    private void onWalletProvisioned(ConsumedEvent<WalletProvisioned> event) {
        WalletProvisioned wallet = event.payload();
        notifyCustomer.notify(
                NewNotification.walletProvisioned(
                        event.id(), occurredAt(event), wallet.customerId(), wallet.handle()));
    }

    private void onFundingCompleted(ConsumedEvent<FundingCompleted> event) {
        FundingCompleted funding = event.payload();
        notifyCustomer.notify(
                NewNotification.fundingCompleted(
                        event.id(), occurredAt(event), funding.customerId(), funding.shown()));
    }

    private void onFundingDeclined(ConsumedEvent<FundingDeclined> event) {
        FundingDeclined funding = event.payload();
        notifyCustomer.notify(
                NewNotification.fundingDeclined(
                        event.id(),
                        occurredAt(event),
                        funding.customerId(),
                        funding.shown(),
                        funding.reason()));
    }

    /**
     * One event, two Notifications, in the event's one inbox transaction. Each is keyed by event
     * and recipient, so a replay adds neither twice.
     */
    private void onTransferCompleted(ConsumedEvent<TransferCompleted> event) {
        TransferCompleted transfer = event.payload();
        notifyCustomer.notify(
                NewNotification.transferSent(
                        event.id(),
                        occurredAt(event),
                        transfer.senderCustomerId(),
                        transfer.shown(),
                        transfer.recipientHandle(),
                        transfer.note()));
        notifyCustomer.notify(
                NewNotification.transferReceived(
                        event.id(),
                        occurredAt(event),
                        transfer.recipientCustomerId(),
                        transfer.shown(),
                        transfer.senderHandle(),
                        transfer.note()));
    }

    /** Only the sender hears of a Declined Transfer; the recipient never knew it was tried. */
    private void onTransferDeclined(ConsumedEvent<TransferDeclined> event) {
        TransferDeclined transfer = event.payload();
        notifyCustomer.notify(
                NewNotification.transferDeclined(
                        event.id(),
                        occurredAt(event),
                        transfer.senderCustomerId(),
                        transfer.shown(),
                        transfer.recipientHandle(),
                        transfer.reason()));
    }

    /** A Notification says when its event happened, so an event without a time can never be one. */
    private static OffsetDateTime occurredAt(ConsumedEvent<?> event) {
        if (event.time() == null) {
            throw new NonRetryableEventException(
                    "%s %s has no ce_time".formatted(event.type(), event.id()));
        }
        return event.time();
    }
}
