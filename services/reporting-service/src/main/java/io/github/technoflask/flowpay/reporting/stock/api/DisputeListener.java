package io.github.technoflask.flowpay.reporting.stock.api;

import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import io.github.technoflask.flowpay.reporting.ConsumedFormats;
import io.github.technoflask.flowpay.reporting.stock.api.ConsumedPayloads.DisputeChanged;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import io.github.technoflask.flowpay.reporting.stock.usecase.RecordDisputeStatus;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Moves each dispute's row forward on {@code DisputeOpened}, {@code DisputeWon} and {@code
 * DisputeLost}, through the platform's inbox. One event per meaning, so the type alone says the
 * status (ADR-0011).
 *
 * <p>Its own consumer group, so the dispute counts are rebuilt alone (ADR-0014).
 */
@Component
public class DisputeListener {

    static final String CONSUMER_GROUP = "reporting-service.disputes";

    private final RecordDisputeStatus recordStatus;
    private final EventDispatcher dispatcher;

    /** Hand-written: the dispatcher is built here from the routes, not injected. */
    public DisputeListener(EventDispatchers dispatchers, RecordDisputeStatus recordStatus) {
        this.recordStatus = recordStatus;
        this.dispatcher =
                dispatchers
                        .builder()
                        .on(
                                ConsumedPayloads.DISPUTE_OPENED,
                                ConsumedFormats.V1,
                                DisputeChanged.class,
                                event -> record(event, DisputeStatus.OPEN))
                        .on(
                                ConsumedPayloads.DISPUTE_WON,
                                ConsumedFormats.V1,
                                DisputeChanged.class,
                                event -> record(event, DisputeStatus.WON))
                        .on(
                                ConsumedPayloads.DISPUTE_LOST,
                                ConsumedFormats.V1,
                                DisputeChanged.class,
                                event -> record(event, DisputeStatus.LOST))
                        .build();
    }

    @KafkaListener(topics = "flowpay.payment.dispute", groupId = CONSUMER_GROUP)
    public void onEvent(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record);
    }

    private void record(ConsumedEvent<DisputeChanged> event, DisputeStatus status) {
        recordStatus.record(event.id(), event.payload().at(status));
    }
}
