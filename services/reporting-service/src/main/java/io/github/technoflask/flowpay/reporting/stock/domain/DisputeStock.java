package io.github.technoflask.flowpay.reporting.stock.domain;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * One dispute as the counts see it: its id, the status an event reports and the disputed amount.
 * Nothing that names a Customer, Wallet or Top-up (ADR-0014).
 *
 * @param disputeId Stripe's {@code dp_…}, opaque
 * @param amount the disputed amount, positive; payment-service never changes it
 */
public record DisputeStock(
        String disputeId, DisputeStatus status, BigDecimal amount, String currency) {

    public DisputeStock {
        Objects.requireNonNull(disputeId, "disputeId");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        if (disputeId.isBlank()) {
            throw new IllegalArgumentException("A dispute id is never blank");
        }
        if (amount.signum() <= 0) {
            throw new IllegalArgumentException("A disputed amount is positive: " + amount);
        }
    }
}
