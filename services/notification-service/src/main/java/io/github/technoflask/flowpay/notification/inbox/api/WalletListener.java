package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldForfeited;
import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldPlaced;
import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldReleased;
import io.github.technoflask.flowpay.contracts.events.wallet.FundingCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.FundingDeclined;
import io.github.technoflask.flowpay.contracts.events.wallet.WalletProvisioned;
import io.github.technoflask.flowpay.notification.inbox.usecase.NotifyCustomer;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Tells a Wallet's owner that it is ready, what became of each Funding, and what a dispute held
 * back, gave back or took, through the platform's inbox. Every other type on the Wallet topic is
 * skipped (ADR-0011).
 *
 * <p>Its own consumer group, as each topic's listener has, so a failing event's retries hold up its
 * own topic alone.
 */
@Component
public class WalletListener {

    static final String CONSUMER_GROUP = "notification-service.notify-wallet";

    private final NotifyCustomer notifyCustomer;
    private final EventDispatcher dispatcher;

    /** Hand-written: the dispatcher is built here from the routes, not injected. */
    public WalletListener(EventDispatchers dispatchers, NotifyCustomer notifyCustomer) {
        this.notifyCustomer = notifyCustomer;
        this.dispatcher =
                dispatchers
                        .builder()
                        .on(
                                WalletProvisioned.TYPE,
                                WalletProvisionedPayload.VERSION,
                                WalletProvisionedPayload.class,
                                this::onWalletProvisioned)
                        .on(
                                FundingCompleted.TYPE,
                                FundingCompletedPayload.VERSION,
                                FundingCompletedPayload.class,
                                this::onFundingCompleted)
                        .on(
                                FundingDeclined.TYPE,
                                FundingDeclinedPayload.VERSION,
                                FundingDeclinedPayload.class,
                                this::onFundingDeclined)
                        .on(
                                DisputeHoldPlaced.TYPE,
                                DisputeHoldPayload.VERSION,
                                DisputeHoldPayload.class,
                                this::onDisputeHoldPlaced)
                        .on(
                                DisputeHoldReleased.TYPE,
                                DisputeHoldPayload.VERSION,
                                DisputeHoldPayload.class,
                                this::onDisputeHoldReleased)
                        .on(
                                DisputeHoldForfeited.TYPE,
                                DisputeHoldPayload.VERSION,
                                DisputeHoldPayload.class,
                                this::onDisputeHoldForfeited)
                        .build();
    }

    @KafkaListener(topics = WalletProvisioned.TOPIC, groupId = CONSUMER_GROUP)
    public void onEvent(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record);
    }

    private void onWalletProvisioned(ConsumedEvent<WalletProvisionedPayload> event) {
        notifyCustomer.notify(Notifications.walletProvisioned(event));
    }

    private void onFundingCompleted(ConsumedEvent<FundingCompletedPayload> event) {
        notifyCustomer.notify(Notifications.fundingCompleted(event));
    }

    private void onFundingDeclined(ConsumedEvent<FundingDeclinedPayload> event) {
        notifyCustomer.notify(Notifications.fundingDeclined(event));
    }

    private void onDisputeHoldPlaced(ConsumedEvent<DisputeHoldPayload> event) {
        notifyCustomer.notify(Notifications.disputeHoldPlaced(event));
    }

    private void onDisputeHoldReleased(ConsumedEvent<DisputeHoldPayload> event) {
        notifyCustomer.notify(Notifications.disputeHoldReleased(event));
    }

    private void onDisputeHoldForfeited(ConsumedEvent<DisputeHoldPayload> event) {
        notifyCustomer.notify(Notifications.disputeHoldForfeited(event));
    }
}
