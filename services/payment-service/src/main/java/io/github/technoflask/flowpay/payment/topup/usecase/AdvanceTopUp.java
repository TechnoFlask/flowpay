package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository.Written;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * Moves a Top-up through its states, for the workflow's activities (S-19.5). Each move is safe to
 * run again, since an activity runs at least once:
 *
 * <ul>
 *   <li>the row is in {@code from} (or one of them): it moves (a guarded update);
 *   <li>it is already in the target state: a retry of a move that worked, so nothing to do;
 *   <li>anything else is a broken invariant: {@link TopUpStateConflictException}.
 * </ul>
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AdvanceTopUp {

    private final TopUpRepository topUps;
    private final Clock clock;

    /** Open Funding refused it; {@code reason} is wallet-service's decline code. */
    public void refuse(UUID id, String reason) {
        move(id, TopUpState.CREATED, TopUpState.REFUSED, Written.walletDeclineReason(reason));
    }

    /** The PaymentIntent exists; the Customer can pay. */
    public void awaitPayment(UUID id, String paymentIntentId) {
        move(
                id,
                TopUpState.CREATED,
                TopUpState.AWAITING_PAYMENT,
                Written.paymentIntent(paymentIntentId));
    }

    /**
     * The PaymentIntent couldn't be created, for a reason that is our fault (S-20.5); the workflow
     * has already released the Funding's reservation.
     */
    public void fail(UUID id) {
        move(id, TopUpState.CREATED, TopUpState.FAILED, Written.nothing());
    }

    /** Stripe confirmed the PaymentIntent is cancelled and the Funding is released (S-20.7). */
    public void cancel(UUID id) {
        move(id, TopUpState.AWAITING_PAYMENT, TopUpState.CANCELLED, Written.nothing());
    }

    /** Stripe says the card was charged. */
    public void paid(UUID id) {
        move(id, TopUpState.AWAITING_PAYMENT, TopUpState.PAID, Written.nothing());
    }

    /** wallet-service credited the Main Balance. */
    public void funded(UUID id) {
        move(id, TopUpState.PAID, TopUpState.FUNDED, Written.nothing());
    }

    /**
     * The card was charged but FundWallet declined; {@code reason} is wallet-service's code.
     * Written before the refund is asked for (S-21.1). Also an operator's retry of a held refund
     * (S-21.14).
     */
    public void refunding(UUID id, String reason) {
        move(
                id,
                List.of(TopUpState.PAID, TopUpState.REFUND_NEEDS_ATTENTION),
                TopUpState.REFUNDING,
                Written.walletDeclineReason(reason));
    }

    /**
     * The refund broke in a way nobody planned for, and waits for an operator (S-21.14). From
     * REFUNDING, or from PAID when the very first move is what broke.
     */
    public void needsAttention(UUID id, String reason) {
        move(
                id,
                List.of(TopUpState.REFUNDING, TopUpState.PAID),
                TopUpState.REFUND_NEEDS_ATTENTION,
                Written.walletDeclineReason(reason));
    }

    /** An operator paid the Customer back outside Stripe while the refund was held (S-21.14). */
    public void refundedManually(UUID id) {
        move(
                id,
                TopUpState.REFUND_NEEDS_ATTENTION,
                TopUpState.REFUNDED_MANUALLY,
                Written.nothing());
    }

    /** Stripe says the refund succeeded (S-21.6). */
    public void refunded(UUID id, String refundId) {
        move(id, TopUpState.REFUNDING, TopUpState.REFUNDED, Written.refund(refundId));
    }

    /**
     * The refund failed or was cancelled, or Stripe wouldn't create one ({@code refundId} null),
     * S-21.3, S-21.8.
     */
    public void refundFailed(UUID id, @Nullable String refundId) {
        move(id, TopUpState.REFUNDING, TopUpState.REFUND_FAILED, Written.refund(refundId));
    }

    /** A refund that had succeeded came back from the card's bank (S-21.6, S-21.10). */
    public void refundFailedAfterSuccess(UUID id) {
        move(id, TopUpState.REFUNDED, TopUpState.REFUND_FAILED, Written.nothing());
    }

    /** The charge was already disputed, so no refund was made (S-21.5). */
    public void disputed(UUID id) {
        move(id, TopUpState.REFUNDING, TopUpState.DISPUTED, Written.nothing());
    }

    private void move(UUID id, TopUpState from, TopUpState to, Written written) {
        move(id, List.of(from), to, written);
    }

    /** Tries each state it may come from in turn; the guard lets at most one of them match. */
    private void move(UUID id, List<TopUpState> froms, TopUpState to, Written written) {
        for (TopUpState from : froms) {
            if (!from.canMoveTo(to)) {
                throw new IllegalArgumentException(
                        "A Top-up never moves from " + from + " to " + to);
            }
        }
        for (TopUpState from : froms) {
            if (topUps.move(id, from, to, written, Timestamps.now(clock))) {
                return;
            }
        }
        TopUp current = topUps.find(id).orElseThrow(() -> new TopUpNotFoundException(id));
        if (current.state() != to || !wasWritten(written, current)) {
            throw new TopUpStateConflictException(current, to);
        }
    }

    /** A move only writes the columns it was given, so only those must match. */
    private static boolean wasWritten(Written written, TopUp current) {
        return matches(written.walletDeclineReason(), current.walletDeclineReason())
                && matches(written.paymentIntentId(), current.paymentIntentId())
                && matches(written.refundId(), current.refundId());
    }

    private static boolean matches(@Nullable String written, @Nullable String stored) {
        return written == null || Objects.equals(written, stored);
    }
}
