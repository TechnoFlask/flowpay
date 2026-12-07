package io.github.technoflask.flowpay.contracts.activities.wallet;

import java.util.Objects;

/**
 * Result of {@code CancelFunding} v1: the Funding's status once the call is done. Only a PENDING
 * Funding is cancelled; one that had already settled keeps its status, which is returned instead.
 *
 * @param outcome {@code CANCELLED}: the Funding is cancelled (by this call or an earlier one) and
 *     its reservation released. {@code COMPLETED}: money already reached the Wallet; after Stripe
 *     confirmed the cancel this means money with no charge behind it, so the caller alerts and
 *     takes no automatic action. {@code DECLINED}: the Funding had already ended with no money
 *     moved; nothing to do.
 */
public record CancelFundingResult(Outcome outcome) {

    public CancelFundingResult {
        Objects.requireNonNull(outcome, "outcome");
    }

    public enum Outcome {
        CANCELLED,
        COMPLETED,
        DECLINED
    }
}
