package io.github.technoflask.flowpay.reporting.flow.api;

import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import io.github.technoflask.flowpay.reporting.ConsumedFormats;
import io.github.technoflask.flowpay.reporting.flow.api.ConsumedPayloads.TransferCompleted;
import io.github.technoflask.flowpay.reporting.flow.domain.Flow;
import io.github.technoflask.flowpay.reporting.flow.usecase.RecordFlowFact;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Records each completed Transfer as a Transfer fact, through the platform's inbox. {@code
 * TransferDeclined} moved no money and is skipped (ADR-0011), as is any other type.
 *
 * <p>Its own consumer group, so the Transfer projection is rebuilt by resetting this group's
 * offsets alone (ADR-0014).
 */
@Component
public class TransferFactListener {

    static final String CONSUMER_GROUP = "reporting-service.transfer-facts";

    private final RecordFlowFact recordFact;
    private final EventDispatcher dispatcher;

    /** Hand-written: the dispatcher is built here from the routes, not injected. */
    public TransferFactListener(EventDispatchers dispatchers, RecordFlowFact recordFact) {
        this.recordFact = recordFact;
        this.dispatcher =
                dispatchers
                        .builder()
                        .on(
                                ConsumedPayloads.TRANSFER_COMPLETED,
                                ConsumedFormats.V1,
                                TransferCompleted.class,
                                this::onTransferCompleted)
                        .build();
    }

    @KafkaListener(topics = "flowpay.wallet.transfer", groupId = CONSUMER_GROUP)
    public void onEvent(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record);
    }

    private void onTransferCompleted(ConsumedEvent<TransferCompleted> event) {
        recordFact.record(Facts.of(Flow.TRANSFER, event));
    }
}
