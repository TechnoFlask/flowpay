package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.contracts.events.kyc.KycRejected;
import io.github.technoflask.flowpay.contracts.events.kyc.KycVerified;
import io.github.technoflask.flowpay.notification.inbox.usecase.NotifyCustomer;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Tells a Customer how their KYC ended, through the platform's inbox. Every other type on the KYC
 * topic is skipped (ADR-0011).
 *
 * <p>Its own consumer group, as each topic's listener has, so a failing event's retries hold up its
 * own topic alone.
 */
@Component
public class KycListener {

    static final String CONSUMER_GROUP = "notification-service.notify-kyc";

    private final NotifyCustomer notifyCustomer;
    private final EventDispatcher dispatcher;

    /** Hand-written: the dispatcher is built here from the routes, not injected. */
    public KycListener(EventDispatchers dispatchers, NotifyCustomer notifyCustomer) {
        this.notifyCustomer = notifyCustomer;
        this.dispatcher =
                dispatchers
                        .builder()
                        .on(
                                KycVerified.TYPE,
                                KycVerifiedPayload.VERSION,
                                KycVerifiedPayload.class,
                                this::onKycVerified)
                        .on(
                                KycRejected.TYPE,
                                KycRejectedPayload.VERSION,
                                KycRejectedPayload.class,
                                this::onKycRejected)
                        .build();
    }

    @KafkaListener(topics = KycVerified.TOPIC, groupId = CONSUMER_GROUP)
    public void onEvent(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record);
    }

    private void onKycVerified(ConsumedEvent<KycVerifiedPayload> event) {
        notifyCustomer.notify(Notifications.kycVerified(event));
    }

    private void onKycRejected(ConsumedEvent<KycRejectedPayload> event) {
        notifyCustomer.notify(Notifications.kycRejected(event));
    }
}
