package io.github.technoflask.flowpay.reporting.stock.api;

import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.reporting.stock.domain.Dispute;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import java.math.BigDecimal;

/** Reads a consumed dispute event as the dispute it reports, at the status its type names. */
final class Disputes {

    private Disputes() {}

    static Dispute of(DisputeStatus status, ConsumedEvent<DisputeChangedPayload> event) {
        DisputeChangedPayload changed = event.payload();
        return new Dispute(
                changed.disputeId(), status, new BigDecimal(changed.amount()), changed.currency());
    }
}
