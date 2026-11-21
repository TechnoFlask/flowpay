package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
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
 * An operator records that a failed refund was paid back outside Stripe: REFUND_FAILED →
 * REFUNDED_MANUALLY (S-21.9). The workflow ended at REFUND_FAILED, so this is a row transition, not
 * a signal. Safe to repeat: a Top-up already REFUNDED_MANUALLY answers as settled.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class SettleTopUpManually {

    private final TopUpRepository topUps;
    private final Authorizer authorizer;
    private final Clock clock;

    /** What the operator is told. */
    public sealed interface Result {}

    /** It is REFUNDED_MANUALLY now (or was already). */
    public record Settled(TopUp topUp) implements Result {}

    /** No such Top-up. */
    public record NotFound() implements Result {}

    /** Only a REFUND_FAILED Top-up owes the Customer money; this one is in another state. */
    public record NotRefundFailed(TopUp topUp) implements Result {}

    /**
     * @throws io.github.technoflask.flowpay.platform.authz.PolicyDeniedException if the caller
     *     isn't {@code ops}
     */
    public Result settle(UUID topUpId) {
        authorizer.enforce(Action.SETTLE_TOP_UP_MANUALLY, new TopUpResource(topUpId));
        Optional<TopUp> found = topUps.find(topUpId);
        if (found.isEmpty()) {
            return new NotFound();
        }
        if (found.get().state() == TopUpState.REFUND_FAILED
                && topUps.move(
                        topUpId,
                        TopUpState.REFUND_FAILED,
                        TopUpState.REFUNDED_MANUALLY,
                        Written.nothing(),
                        Timestamps.now(clock))) {
            log.info("Top-up {} was paid back outside Stripe: REFUNDED_MANUALLY", topUpId);
        }
        // Re-read: the move above, a repeat, or a race decides what it is now.
        TopUp now = topUps.find(topUpId).orElseThrow();
        return now.state() == TopUpState.REFUNDED_MANUALLY
                ? new Settled(now)
                : new NotRefundFailed(now);
    }
}
