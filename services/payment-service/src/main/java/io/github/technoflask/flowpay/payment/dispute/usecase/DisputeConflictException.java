package io.github.technoflask.flowpay.payment.dispute.usecase;

import org.jspecify.annotations.Nullable;

/**
 * The workflow asked for something the Dispute record can't take: a move its status forbids, a
 * second hold with another amount, a dispute or Top-up that isn't there. A bug, never business.
 */
public class DisputeConflictException extends RuntimeException {

    public DisputeConflictException(@Nullable String message) {
        super(message);
    }
}
