package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.HeldRefundDecision;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.TopUpResource;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * An operator retries a refund its workflow holds REFUND_NEEDS_ATTENTION (S-21.14), once the cause
 * is fixed. The workflow moves the row back to REFUNDING and runs the refund again; it is
 * idempotent on the Top-up id, so a refund Stripe already made is adopted, not doubled. Breaking
 * again holds it again, with a fresh alert.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class RetryTopUpRefund {

    private final TopUpRepository topUps;
    private final TopUpSaga saga;
    private final Authorizer authorizer;

    /** What the operator is told. */
    public sealed interface Result {}

    /** The workflow took the retry; the Top-up as it is now (REFUNDING, or further along). */
    public record Retried(TopUp topUp) implements Result {}

    /** No such Top-up. */
    public record NotFound() implements Result {}

    /** Its workflow isn't holding a refund, so there is nothing to retry. */
    public record NotNeedingAttention(TopUp topUp) implements Result {}

    /**
     * @throws io.github.technoflask.flowpay.platform.authz.PolicyDeniedException if the caller
     *     isn't {@code ops}
     * @throws TopUpSaga.UnavailableException if the workflow can't be reached
     */
    public Result retry(UUID topUpId) {
        authorizer.enforce(Action.RETRY_TOP_UP_REFUND, new TopUpResource(topUpId));
        Optional<TopUp> found = topUps.find(topUpId);
        if (found.isEmpty()) {
            return new NotFound();
        }
        boolean taken =
                found.get().state().mayHoldRefund()
                        && saga.decideHeldRefund(topUpId, new HeldRefundDecision.Retry());
        TopUp now = topUps.find(topUpId).orElseThrow();
        return taken ? new Retried(now) : new NotNeedingAttention(now);
    }
}
