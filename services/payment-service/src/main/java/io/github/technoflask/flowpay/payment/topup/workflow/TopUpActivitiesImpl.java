package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.payment.topup.domain.ManualSettlement;
import io.github.technoflask.flowpay.payment.topup.usecase.AdvanceTopUp;
import io.github.technoflask.flowpay.payment.topup.usecase.TopUpNotFoundException;
import io.github.technoflask.flowpay.payment.topup.usecase.TopUpStateConflictException;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.ActivityImpl;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Maps each move to {@link AdvanceTopUp}. A missing Top-up or a move its state forbids is a broken
 * invariant, so it fails non-retryable (S-18.5's three kinds); anything else, such as the database
 * being down, propagates and Temporal retries it.
 */
@Component
@ActivityImpl(taskQueues = TopUpWorkflow.TASK_QUEUE)
@RequiredArgsConstructor
@Slf4j
public class TopUpActivitiesImpl implements TopUpActivities {

    static final String TOP_UP_NOT_FOUND = "TopUpNotFound";
    static final String TOP_UP_STATE_CONFLICT = "TopUpStateConflict";

    private final AdvanceTopUp advance;

    @Override
    public void refuse(UUID topUpId, String reason) {
        guarded(() -> advance.refuse(topUpId, reason));
    }

    @Override
    public void awaitPayment(UUID topUpId, String paymentIntentId) {
        guarded(() -> advance.awaitPayment(topUpId, paymentIntentId));
    }

    @Override
    public void fail(UUID topUpId) {
        guarded(() -> advance.fail(topUpId));
    }

    @Override
    public void cancel(UUID topUpId) {
        guarded(() -> advance.cancel(topUpId));
    }

    @Override
    public void paid(UUID topUpId) {
        guarded(() -> advance.paid(topUpId));
    }

    @Override
    public void funded(UUID topUpId) {
        guarded(() -> advance.funded(topUpId));
    }

    @Override
    public void refunding(UUID topUpId, String walletDeclineReason) {
        guarded(() -> advance.refunding(topUpId, walletDeclineReason));
    }

    @Override
    public void refunded(UUID topUpId, String refundId) {
        guarded(() -> advance.refunded(topUpId, refundId));
    }

    @Override
    public void refundFailed(UUID topUpId, @Nullable String refundId) {
        guarded(() -> advance.refundFailed(topUpId, refundId));
    }

    @Override
    public void refundFailedAfterSuccess(UUID topUpId) {
        guarded(() -> advance.refundFailedAfterSuccess(topUpId));
    }

    @Override
    public void disputed(UUID topUpId) {
        guarded(() -> advance.disputed(topUpId));
    }

    @Override
    public void needsAttention(UUID topUpId, String walletDeclineReason) {
        guarded(() -> advance.needsAttention(topUpId, walletDeclineReason));
    }

    @Override
    public void refundedManually(UUID topUpId, ManualSettlement settlement) {
        guarded(() -> advance.refundedManually(topUpId, settlement));
    }

    private static void guarded(Runnable move) {
        try {
            move.run();
        } catch (TopUpNotFoundException e) {
            throw failure(e, TOP_UP_NOT_FOUND);
        } catch (TopUpStateConflictException e) {
            throw failure(e, TOP_UP_STATE_CONFLICT);
        }
    }

    private static ApplicationFailure failure(RuntimeException cause, String type) {
        log.warn("Top-up activity failed, not retryable ({}): {}", type, cause.getMessage());
        return ApplicationFailure.newNonRetryableFailureWithCause(cause.getMessage(), type, cause);
    }
}
