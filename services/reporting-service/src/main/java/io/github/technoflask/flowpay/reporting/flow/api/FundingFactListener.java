package io.github.technoflask.flowpay.reporting.flow.api;

import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventDispatcher;
import io.github.technoflask.flowpay.platform.events.EventDispatchers;
import io.github.technoflask.flowpay.reporting.ConsumedFormats;
import io.github.technoflask.flowpay.reporting.flow.api.ConsumedPayloads.FundingCompleted;
import io.github.technoflask.flowpay.reporting.flow.domain.Flow;
import io.github.technoflask.flowpay.reporting.flow.usecase.RecordFlowFact;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Records each completed Funding as a pay-in fact, through the platform's inbox. Every other type
 * on the Wallet topic ({@code FundingDeclined}, {@code WalletProvisioned}, dispute holds) is
 * skipped (ADR-0011).
 *
 * <p>Its own consumer group, so the pay-in projection is rebuilt by resetting this group's offsets
 * alone, leaving the Transfer facts as they are (ADR-0014).
 */
@Component
public class FundingFactListener {

    static final String CONSUMER_GROUP = "reporting-service.funding-facts";

    private final RecordFlowFact recordFact;
    private final EventDispatcher dispatcher;

    /** Hand-written: the dispatcher is built here from the routes, not injected. */
    public FundingFactListener(EventDispatchers dispatchers, RecordFlowFact recordFact) {
        this.recordFact = recordFact;
        this.dispatcher =
                dispatchers
                        .builder()
                        .on(
                                ConsumedPayloads.FUNDING_COMPLETED,
                                ConsumedFormats.V1,
                                FundingCompleted.class,
                                this::onFundingCompleted)
                        .build();
    }

    @KafkaListener(topics = "flowpay.wallet.wallet", groupId = CONSUMER_GROUP)
    public void onEvent(ConsumerRecord<String, String> record) {
        dispatcher.dispatch(record);
    }

    private void onFundingCompleted(ConsumedEvent<FundingCompleted> event) {
        recordFact.record(Facts.of(Flow.FUNDING, event));
    }
}
