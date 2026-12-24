package io.github.technoflask.flowpay.payment.dispute.persistence;

import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import io.github.technoflask.flowpay.payment.reconciliation.domain.DisputeRecords;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The reconciliation's read of Disputes (S-24.3), implemented by their owner: the reconciliation
 * gets the reads it needs through this port, never {@code dispute} itself (ADR-0005).
 */
@Component
@RequiredArgsConstructor
class DisputeReconciliationRecords implements DisputeRecords {

    private final DisputeRepository disputes;

    @Override
    public Optional<Dispute> byId(String disputeId) {
        return disputes.find(disputeId);
    }

    @Override
    public List<Dispute> openedOrChangedBetween(
            Instant from, Instant to, @Nullable String after, int limit) {
        return disputes.findOpenedOrChangedBetween(from, to, after, limit);
    }
}
