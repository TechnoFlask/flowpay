package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.HeldRefundDecision;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository.Written;
import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.TopUpResource;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Clock;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * An operator records that a Customer whose refund didn't happen was paid back outside Stripe: the
 * Top-up ends REFUNDED_MANUALLY. Who moves the row depends on whether its workflow is still open:
 *
 * <ul>
 *   <li>REFUND_FAILED: the workflow has closed, so this is a row transition (S-21.9);
 *   <li>a refund held for an operator (S-21.14): the workflow is open and stays the row's only
 *       writer, so it is given the decision and moves the row itself.
 * </ul>
 *
 * <p>Safe to repeat: a Top-up already REFUNDED_MANUALLY answers as settled.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class SettleTopUpManually {

    private final TopUpRepository topUps;
    private final TopUpSaga saga;
    private final Authorizer authorizer;
    private final Clock clock;

    /** What the operator is told. */
    public sealed interface Result {}

    /** It is REFUNDED_MANUALLY now (or was already). */
    public record Settled(TopUp topUp) implements Result {}

    /** No such Top-up. */
    public record NotFound() implements Result {}

    /**
     * Only a Top-up that owes the Customer a refund can be settled: REFUND_FAILED, or held for an
     * operator. This one is neither.
     */
    public record NotSettleable(TopUp topUp) implements Result {}

    /**
     * @throws io.github.technoflask.flowpay.platform.authz.PolicyDeniedException if the caller
     *     isn't {@code ops}
     * @throws TopUpSaga.UnavailableException if a held refund's workflow can't be reached
     */
    public Result settle(UUID topUpId) {
        authorizer.enforce(Action.SETTLE_TOP_UP_MANUALLY, new TopUpResource(topUpId));
        Optional<TopUp> found = topUps.find(topUpId);
        if (found.isEmpty()) {
            return new NotFound();
        }
        TopUpState state = found.get().state();
        if (state == TopUpState.REFUND_FAILED) {
            settleClosed(topUpId);
        } else if (state.mayHoldRefund()) {
            saga.decideHeldRefund(topUpId, HeldRefundDecision.SETTLE_MANUALLY);
        }
        // Re-read: the move, a repeat, or a race decides what it is now.
        TopUp now = topUps.find(topUpId).orElseThrow();
        return now.state() == TopUpState.REFUNDED_MANUALLY
                ? new Settled(now)
                : new NotSettleable(now);
    }

    private void settleClosed(UUID topUpId) {
        if (topUps.move(
                topUpId,
                TopUpState.REFUND_FAILED,
                TopUpState.REFUNDED_MANUALLY,
                Written.nothing(),
                Timestamps.now(clock))) {
            log.info("Top-up {} was paid back outside Stripe: REFUNDED_MANUALLY", topUpId);
        }
    }
}
