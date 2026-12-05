package io.github.technoflask.flowpay.kyc.application.api;

import io.github.technoflask.flowpay.kyc.application.usecase.KycApplicationSubmitted;
import io.github.technoflask.flowpay.kyc.application.usecase.VerifyKycApplication;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * kyc-service consumes its own {@code KycApplicationSubmitted} to verify the application (#10):
 * through the outbox, so a crash between submitting and verifying loses nothing. Every other type
 * on the topic is skipped (ADR-0011).
 */
@Component
class KycApplicationEventListener {

    static final String GROUP = "kyc-service.verify-application";

    private final EventDispatcher dispatcher;

    /** Hand-written: the dispatcher is built here from the routes, not injected. */
    KycApplicationEventListener(EventDispatchers dispatchers, VerifyKycApplication verify) {
        this.dispatcher =
                dispatchers
                        .builder()
                        .onPrepared(
                                KycApplicationSubmitted.TYPE,
                                KycApplicationSubmitted.VERSION,
                                KycApplicationSubmitted.class,
                                verify)
                        .build();
    }

    @KafkaListener(topics = KycApplicationSubmitted.TOPIC, groupId = GROUP)
    void onEvent(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record);
    }
}
