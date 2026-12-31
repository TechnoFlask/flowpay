package io.github.technoflask.flowpay.reporting.stock.api;

import io.github.technoflask.flowpay.contracts.events.wallet.WalletProvisioned;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import io.github.technoflask.flowpay.reporting.shared.Days;
import io.github.technoflask.flowpay.reporting.stock.usecase.RecordWallet;
import java.time.LocalDate;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Counts each provisioned Wallet, through the platform's inbox. Every other type on the Wallet
 * topic (Fundings, dispute holds) is skipped (ADR-0011).
 *
 * <p>Its own consumer group, so the Wallet count is rebuilt alone (ADR-0014).
 */
@Component
public class WalletListener {

    static final String CONSUMER_GROUP = "reporting-service.wallets";

    private final RecordWallet recordWallet;
    private final EventDispatcher dispatcher;

    /** Hand-written: the dispatcher is built here from the routes, not injected. */
    public WalletListener(EventDispatchers dispatchers, RecordWallet recordWallet) {
        this.recordWallet = recordWallet;
        this.dispatcher =
                dispatchers
                        .builder()
                        .on(
                                WalletProvisioned.TYPE,
                                WalletProvisionedPayload.VERSION,
                                WalletProvisionedPayload.class,
                                this::onWalletProvisioned)
                        .build();
    }

    @KafkaListener(topics = WalletProvisioned.TOPIC, groupId = CONSUMER_GROUP)
    public void onEvent(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record);
    }

    /** The day is the event's own, not the day it was consumed. */
    private void onWalletProvisioned(ConsumedEvent<WalletProvisionedPayload> event) {
        LocalDate openedOn = LocalDate.ofInstant(event.requiredTime().toInstant(), Days.ZONE);
        recordWallet.record(event.id(), event.payload().walletId(), openedOn);
    }
}
