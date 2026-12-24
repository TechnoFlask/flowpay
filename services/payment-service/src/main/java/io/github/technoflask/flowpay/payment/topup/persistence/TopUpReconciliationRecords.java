package io.github.technoflask.flowpay.payment.topup.persistence;

import io.github.technoflask.flowpay.payment.reconciliation.domain.TopUpRecords;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The reconciliation's read of Top-ups (S-24.3), implemented by their owner: the reconciliation
 * gets the reads it needs through this port, never {@code top_up} itself (ADR-0005).
 */
@Component
@RequiredArgsConstructor
class TopUpReconciliationRecords implements TopUpRecords {

    private final TopUpRepository topUps;

    @Override
    public Optional<TopUp> byPaymentIntent(String paymentIntentId) {
        return topUps.findByPaymentIntent(paymentIntentId);
    }

    @Override
    public List<TopUp> createdOrChangedBetween(
            Instant from, Instant to, @Nullable UUID after, int limit) {
        return topUps.findCreatedOrChangedBetween(from, to, after, limit);
    }
}
