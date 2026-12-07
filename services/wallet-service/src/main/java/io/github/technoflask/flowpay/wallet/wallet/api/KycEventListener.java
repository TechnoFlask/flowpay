package io.github.technoflask.flowpay.wallet.wallet.api;

import io.github.technoflask.flowpay.contracts.events.kyc.KycVerified;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * wallet-service provisions a Wallet from {@code KycVerified} (#11, ADR-0003). Every other type on
 * kyc's topic is skipped (ADR-0011).
 */
@Component
class KycEventListener {

    static final String GROUP = "wallet-service.provision-wallet";

    private final EventDispatcher dispatcher;

    // Written by hand, not Lombok: the constructor builds the dispatcher from its parameters.
    KycEventListener(EventDispatchers dispatchers, ProvisionWallet provision) {
        this.dispatcher =
                dispatchers
                        .builder()
                        .on(KycVerified.TYPE, KycVerified.VERSION, KycVerified.class, provision)
                        .build();
    }

    @KafkaListener(topics = KycVerified.TOPIC, groupId = GROUP)
    void onEvent(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record);
    }
}
