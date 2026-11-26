package io.github.technoflask.flowpay.reporting.flow.usecase;

import io.github.technoflask.flowpay.reporting.flow.domain.FlowFact;
import io.github.technoflask.flowpay.reporting.flow.persistence.FlowFactRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Records a pay-in or a Transfer as a fact. Runs in the event's inbox transaction, so a redelivered
 * event never reaches it; an event that gets past the inbox anyway (its row purged, then the event
 * replayed) still adds no second row.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecordFlowFact {

    private final FlowFactRepository facts;

    /** Logs the event id and flow only, never the payload (ADR-0014). */
    public void record(FlowFact fact) {
        if (!facts.insert(fact)) {
            log.debug("Event {} is already a {} fact; skipping", fact.eventId(), fact.flow());
            return;
        }
        log.info("Recorded event {} as a {} fact", fact.eventId(), fact.flow());
    }
}
