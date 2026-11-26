package io.github.technoflask.flowpay.reporting.stock.usecase;

import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStock;
import io.github.technoflask.flowpay.reporting.stock.persistence.DisputeRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Moves a dispute's row forward to the status an event reports. A status the row already has, or is
 * past, changes nothing: a redelivery, a WON then LOST, an OPEN after a WON. So the counts are per
 * dispute, never per event.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RecordDisputeStatus {

    private final DisputeRepository disputes;

    /** Logs the event id and status only (ADR-0014). */
    public void record(UUID eventId, DisputeStock dispute) {
        if (!disputes.moveForward(dispute)) {
            log.debug(
                    "Event {} reports {}, which its dispute is at or past; skipping",
                    eventId,
                    dispute.status());
            return;
        }
        log.info("Event {} moved its dispute to {}", eventId, dispute.status());
    }
}
