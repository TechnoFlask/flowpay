package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.contracts.events.wallet.TransferCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.TransferDeclined;
import io.github.technoflask.flowpay.notification.inbox.usecase.NotifyCustomer;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Tells both Customers of a Completed Transfer, and the sender of a Declined one, through the
 * platform's inbox.
 *
 * <p>Its own consumer group, as each topic's listener has, so a failing event's retries hold up its
 * own topic alone.
 */
@Component
public class TransferListener {

    static final String CONSUMER_GROUP = "notification-service.notify-transfer";

    private final NotifyCustomer notifyCustomer;
    private final EventDispatcher dispatcher;

    /** Hand-written: the dispatcher is built here from the routes, not injected. */
    public TransferListener(EventDispatchers dispatchers, NotifyCustomer notifyCustomer) {
        this.notifyCustomer = notifyCustomer;
        this.dispatcher =
                dispatchers
                        .builder()
                        .on(
                                TransferCompleted.TYPE,
                                TransferCompletedPayload.VERSION,
                                TransferCompletedPayload.class,
                                this::onTransferCompleted)
                        .on(
                                TransferDeclined.TYPE,
                                TransferDeclinedPayload.VERSION,
                                TransferDeclinedPayload.class,
                                this::onTransferDeclined)
                        .build();
    }

    @KafkaListener(topics = TransferCompleted.TOPIC, groupId = CONSUMER_GROUP)
    public void onEvent(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record);
    }

    /**
     * One event, two Notifications, in the event's one inbox transaction. Each is keyed by event
     * and recipient, so a replay adds neither twice.
     */
    private void onTransferCompleted(ConsumedEvent<TransferCompletedPayload> event) {
        notifyCustomer.notify(Notifications.transferSent(event));
        notifyCustomer.notify(Notifications.transferReceived(event));
    }

    private void onTransferDeclined(ConsumedEvent<TransferDeclinedPayload> event) {
        notifyCustomer.notify(Notifications.transferDeclined(event));
    }
}
