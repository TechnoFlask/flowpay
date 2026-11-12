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
 * <p>Failures are retried in place, then sent to the DLT, by the platform's error handler. Ordering
 * does not matter here, so {@code @RetryableTopic} would also do; staying on the platform's handler
 * needs no retry topics.
 */
@Component
public class NotificationEventListener {

    static final String CONSUMER_GROUP = "notification-service.notify-customer";

    private final EventDispatcher dispatcher;

    public NotificationEventListener(EventDispatchers dispatchers, NotifyCustomer notifyCustomer) {
        this.dispatcher =
                dispatchers
                        .builder()
                        .on(
                                ConsumedPayloads.KYC_VERIFIED,
                                1,
                                KycVerified.class,
                                event ->
                                        notifyCustomer.notify(
                                                NewNotification.kycVerified(
                                                        event.id(),
                                                        occurredAt(event),
                                                        event.payload().customerId())))
                        .on(
                                ConsumedPayloads.KYC_REJECTED,
                                1,
                                KycRejected.class,
                                event ->
                                        notifyCustomer.notify(
                                                NewNotification.kycRejected(
                                                        event.id(),
                                                        occurredAt(event),
                                                        event.payload().customerId())))
                        .on(
                                ConsumedPayloads.WALLET_PROVISIONED,
                                1,
                                WalletProvisioned.class,
                                event ->
                                        notifyCustomer.notify(
                                                NewNotification.walletProvisioned(
                                                        event.id(),
                                                        occurredAt(event),
                                                        event.payload().customerId(),
                                                        event.payload().handle())))
                        .on(
                                ConsumedPayloads.FUNDING_COMPLETED,
                                1,
                                FundingCompleted.class,
                                event ->
                                        notifyCustomer.notify(
                                                NewNotification.fundingCompleted(
                                                        event.id(),
                                                        occurredAt(event),
                                                        event.payload().customerId(),
                                                        event.payload().shown())))
                        .on(
                                ConsumedPayloads.FUNDING_DECLINED,
                                1,
                                FundingDeclined.class,
                                event ->
                                        notifyCustomer.notify(
                                                NewNotification.fundingDeclined(
                                                        event.id(),
                                                        occurredAt(event),
                                                        event.payload().customerId(),
                                                        event.payload().shown(),
                                                        event.payload().reason())))
                        // One event, two Notifications in the event's one inbox transaction. Each
                        // is keyed by event and recipient, so a replay adds neither twice.
                        .on(
                                ConsumedPayloads.TRANSFER_COMPLETED,
                                1,
                                TransferCompleted.class,
                                event -> {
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
                                })
                        .on(
                                ConsumedPayloads.TRANSFER_DECLINED,
                                1,
                                TransferDeclined.class,
                                event ->
                                        notifyCustomer.notify(
                                                NewNotification.transferDeclined(
                                                        event.id(),
                                                        occurredAt(event),
                                                        event.payload().senderCustomerId(),
                                                        event.payload().shown(),
                                                        event.payload().recipientHandle(),
                                                        event.payload().reason())))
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

    /** A Notification says when its event happened, so an event without a time can never be one. */
    private static OffsetDateTime occurredAt(ConsumedEvent<?> event) {
        if (event.time() == null) {
            throw new NonRetryableEventException(
                    "%s %s has no ce_time".formatted(event.type(), event.id()));
        }
        return event.time();
    }
}
