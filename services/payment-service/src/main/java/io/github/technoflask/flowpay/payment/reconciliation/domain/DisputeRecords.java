package io.github.technoflask.flowpay.payment.reconciliation.domain;

import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The Disputes the reconciliation reads, through {@code dispute}'s methods, never its table
 * (ADR-0005). Implemented by {@code dispute}.
 */
public interface DisputeRecords {

    Optional<Dispute> byId(String disputeId);

    /**
     * A keyset page of the Disputes Stripe opened in {@code [from, to)}, or that last changed here
     * in it, ordered by id. A dispute's status moves weeks after it opens.
     *
     * @param after the last id of the previous page; null for the first
     */
    List<Dispute> openedOrChangedBetween(
            Instant from, Instant to, @Nullable String after, int limit);
}
