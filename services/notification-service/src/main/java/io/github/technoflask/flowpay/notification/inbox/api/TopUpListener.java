package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.contracts.events.payment.TopUpRefunded;
import io.github.technoflask.flowpay.notification.inbox.usecase.NotifyCustomer;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Tells a Customer that a Top-up's money is back on their card, through the platform's inbox. How a
 * Top-up went otherwise comes from wallet-service, as its Funding ({@link WalletListener}).
 *
 * <p>Its own consumer group, as each topic's listener has, so a failing event's retries hold up its
 * own topic alone.
 */
@Component
public class TopUpListener {

    static final String CONSUMER_GROUP = "notification-service.notify-top-up";

    private final NotifyCustomer notifyCustomer;
    private final EventDispatcher dispatcher;

    /** Hand-written: the dispatcher is built here from the routes, not injected. */
    public TopUpListener(EventDispatchers dispatchers, NotifyCustomer notifyCustomer) {
        this.notifyCustomer = notifyCustomer;
        this.dispatcher =
                dispatchers
                        .builder()
                        .on(
                                TopUpRefunded.TYPE,
                                TopUpRefundedPayload.VERSION,
                                TopUpRefundedPayload.class,
                                this::onTopUpRefunded)
                        .build();
    }

    @KafkaListener(topics = TopUpRefunded.TOPIC, groupId = CONSUMER_GROUP)
    public void onEvent(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record);
    }

    private void onTopUpRefunded(ConsumedEvent<TopUpRefundedPayload> event) {
        notifyCustomer.notify(Notifications.topUpRefunded(event));
    }
}
