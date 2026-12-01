package io.github.technoflask.flowpay.reporting.flow.api;

import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.NonRetryableEventException;
import io.github.technoflask.flowpay.reporting.flow.domain.Flow;
import io.github.technoflask.flowpay.reporting.flow.domain.FlowFact;
import io.github.technoflask.flowpay.reporting.flow.domain.Slot;
import java.math.BigDecimal;

/** Reads a consumed event as the fact it records; both listeners share it. */
final class Facts {

    private Facts() {}

    /**
     * @throws NonRetryableEventException if the event has no {@code ce_time}: its day is the
     *     event's own
     */
    static FlowFact of(Flow flow, ConsumedEvent<? extends MovedMoney> event) {
        MovedMoney moved = event.payload();
        return new FlowFact(
                event.id(),
                flow,
                Slot.of(event.requiredTime()),
                new BigDecimal(moved.amount()),
                moved.currency());
    }
}
