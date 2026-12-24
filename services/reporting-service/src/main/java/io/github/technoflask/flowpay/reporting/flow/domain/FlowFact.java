package io.github.technoflask.flowpay.reporting.flow.domain;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * One event that moved money, as reporting keeps it: which event, its slot, how much. Nothing that
 * names a Customer, a Wallet, a Funding or a Transfer (ADR-0014).
 *
 * @param eventId the event's {@code ce_id}, the fact's key
 * @param amount positive, as the event carried it
 * @param currency ISO 4217, INR only for now (ADR-0004): an event in a currency wallet-service adds
 *     later goes to the DLT until reporting adds it too
 */
public record FlowFact(UUID eventId, Flow flow, Slot slot, BigDecimal amount, String currency) {

    public FlowFact {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(flow, "flow");
        Objects.requireNonNull(slot, "slot");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("A fact's amount is positive");
        }
    }
}
