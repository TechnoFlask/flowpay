package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Clock;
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
 *   <li>the row is in {@code from}: it moves (a guarded update);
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
        move(id, TopUpState.CREATED, TopUpState.REFUSED, reason, null);
    }

    /** The PaymentIntent exists; the Customer can pay. */
    public void awaitPayment(UUID id, String paymentIntentId) {
        move(id, TopUpState.CREATED, TopUpState.AWAITING_PAYMENT, null, paymentIntentId);
    }

    /**
     * The PaymentIntent couldn't be created, for a reason that is our fault (S-20.5); the workflow
     * has already released the Funding's reservation.
     */
    public void fail(UUID id) {
        move(id, TopUpState.CREATED, TopUpState.FAILED, null, null);
    }

    /** Stripe confirmed the PaymentIntent is cancelled and the Funding is released (S-20.7). */
    public void cancel(UUID id) {
        move(id, TopUpState.AWAITING_PAYMENT, TopUpState.CANCELLED, null, null);
    }

    /** Stripe says the card was charged. */
    public void paid(UUID id) {
        move(id, TopUpState.AWAITING_PAYMENT, TopUpState.PAID, null, null);
    }

    /** wallet-service credited the Main Balance. */
    public void funded(UUID id) {
        move(id, TopUpState.PAID, TopUpState.FUNDED, null, null);
    }

    private void move(
            UUID id,
            TopUpState from,
            TopUpState to,
            @Nullable String refusalReason,
            @Nullable String paymentIntentId) {
        if (!from.canMoveTo(to)) {
            throw new IllegalArgumentException("A Top-up never moves from " + from + " to " + to);
        }
        if (topUps.move(id, from, to, refusalReason, paymentIntentId, Timestamps.now(clock))) {
            return;
        }
        TopUp current = topUps.find(id).orElseThrow(() -> new TopUpNotFoundException(id));
        // A move only writes the columns it was given, so only those must match.
        boolean alreadyDone =
                current.state() == to
                        && (refusalReason == null || refusalReason.equals(current.refusalReason()))
                        && (paymentIntentId == null
                                || paymentIntentId.equals(current.paymentIntentId()));
        if (!alreadyDone) {
            throw new TopUpStateConflictException(current, to);
        }
    }
}
