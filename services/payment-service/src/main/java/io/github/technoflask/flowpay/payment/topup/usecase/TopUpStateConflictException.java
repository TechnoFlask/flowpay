package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;

/**
 * A move the Top-up's stored state doesn't allow, and not a retry of one that worked: two writers
 * disagree about the Top-up, a broken invariant.
 */
public class TopUpStateConflictException extends RuntimeException {

    public TopUpStateConflictException(TopUp current, TopUpState target) {
        super(
                "Top-up "
                        + current.id()
                        + " is "
                        + current.state()
                        + " and can't be moved to "
                        + target);
    }
}
