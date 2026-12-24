package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.payment.topup.domain.ManualSettlement;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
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
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * An operator records that a Customer whose refund didn't happen was paid back outside Stripe: the
 * Top-up ends REFUNDED_MANUALLY, with who paid and the payment's reference.
 *
 * <p>Stripe is asked first, so nobody is paid twice: a refund can break after Stripe has made it. A
 * refund that succeeded or is pending there stops the settlement. The answer can't go stale before
 * the settlement lands: a held workflow makes no refund while it waits.
 *
 * <p>Who moves the row depends on whether its workflow is still open:
 *
 * <ul>
 *   <li>REFUND_FAILED: the workflow has closed, so this is a row transition;
 *   <li>a refund held for an operator: the workflow is open and stays the row's only writer, so it
 *       is given the decision and moves the row itself.
 * </ul>
 *
 * <p>Safe to repeat with the same reference. A different one is refused: it is a second payment.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class SettleTopUpManually {

    private final TopUpRepository topUps;
    private final TopUpSaga saga;
    private final PaymentGateway gateway;
    private final Authorizer authorizer;
    private final Clock clock;

    /** What the operator is told. */
    public sealed interface Result {}

    /** It is REFUNDED_MANUALLY now, with this payment (or was already). */
    public record Settled(TopUp topUp) implements Result {}

    /** No such Top-up. */
    public record NotFound() implements Result {}

    /**
     * Only a Top-up that owes the Customer a refund can be settled: REFUND_FAILED, or held for an
     * operator. This one is neither.
     */
    public record NotSettleable(TopUp topUp) implements Result {}

    /** It was settled before, with another payment: the Customer may have been paid twice. */
    public record SettledOtherwise(TopUp topUp) implements Result {}

    /** Stripe already returned the money, or is returning it: paying by hand would double it. */
    public record RefundedAtProvider(TopUp topUp, String refundId) implements Result {}

    /**
     * @throws io.github.technoflask.flowpay.platform.authz.PolicyDeniedException if the caller
     *     isn't {@code ops}
     * @throws io.github.technoflask.flowpay.payment.topup.domain.PaymentGatewayUnavailableException
     *     if Stripe can't be asked: never settled unchecked
     * @throws TopUpSaga.UnavailableException if a held refund's workflow can't be reached
     */
    public Result settle(UUID topUpId, ManualSettlement settlement) {
        authorizer.enforce(Action.SETTLE_TOP_UP_MANUALLY, new TopUpResource(topUpId));
        Optional<TopUp> found = topUps.find(topUpId);
        if (found.isEmpty()) {
            return new NotFound();
        }
        TopUp topUp = found.get();
        TopUpState state = topUp.state();
        if (state == TopUpState.REFUND_FAILED || state.mayHoldRefund()) {
            Optional<Refund> live = liveRefund(topUp);
            if (live.isPresent()) {
                return new RefundedAtProvider(topUp, live.get().id());
            }
            if (state == TopUpState.REFUND_FAILED) {
                settleClosed(topUpId, settlement);
            } else {
                saga.decideHeldRefund(topUpId, new HeldRefundDecision.SettleManually(settlement));
            }
        }
        // Re-read: the move, a repeat, or a race decides what it is now.
        return answer(topUps.find(topUpId).orElseThrow(), settlement);
    }

    private Optional<Refund> liveRefund(TopUp topUp) {
        String paymentIntentId = Objects.requireNonNull(topUp.paymentIntentId(), "paymentIntentId");
        return gateway.refunds(paymentIntentId).stream().filter(Refund::live).findFirst();
    }

    private void settleClosed(UUID topUpId, ManualSettlement settlement) {
        if (topUps.move(
                topUpId,
                TopUpState.REFUND_FAILED,
                TopUpState.REFUNDED_MANUALLY,
                Written.settlement(settlement),
                Timestamps.now(clock))) {
            log.info("Top-up {} was paid back outside Stripe: REFUNDED_MANUALLY", topUpId);
        }
    }

    /** One settled before references were recorded can't show it was this payment. */
    private Result answer(TopUp now, ManualSettlement settlement) {
        if (now.state() != TopUpState.REFUNDED_MANUALLY) {
            return new NotSettleable(now);
        }
        return topUps.findSettlement(now.id()).filter(settlement::isSamePaymentAs).isPresent()
                ? new Settled(now)
                : new SettledOtherwise(now);
    }
}
