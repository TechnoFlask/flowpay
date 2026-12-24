package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.payment.topup.domain.ManualSettlement;
import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The Top-up's row, moved by its workflow (S-19.5): workflow code can't touch the database, since
 * it replays. Each move is idempotent: a retry of a move that worked does nothing.
 */
@ActivityInterface
public interface TopUpActivities {

    @ActivityMethod(name = "RefuseTopUp")
    void refuse(UUID topUpId, String reason);

    @ActivityMethod(name = "AwaitTopUpPayment")
    void awaitPayment(UUID topUpId, String paymentIntentId);

    @ActivityMethod(name = "MarkTopUpFailed")
    void fail(UUID topUpId);

    @ActivityMethod(name = "MarkTopUpCancelled")
    void cancel(UUID topUpId);

    @ActivityMethod(name = "MarkTopUpPaid")
    void paid(UUID topUpId);

    @ActivityMethod(name = "MarkTopUpFunded")
    void funded(UUID topUpId);

    @ActivityMethod(name = "MarkTopUpRefunding")
    void refunding(UUID topUpId, String walletDeclineReason);

    @ActivityMethod(name = "MarkTopUpRefunded")
    void refunded(UUID topUpId, String refundId);

    /** {@code refundId} is null when Stripe refused to create the refund. */
    @ActivityMethod(name = "MarkTopUpRefundFailed")
    void refundFailed(UUID topUpId, @Nullable String refundId);

    @ActivityMethod(name = "MarkTopUpRefundFailedAfterSuccess")
    void refundFailedAfterSuccess(UUID topUpId);

    @ActivityMethod(name = "MarkTopUpDisputed")
    void disputed(UUID topUpId);

    /** The refund broke and waits for an operator (S-21.14). */
    @ActivityMethod(name = "MarkTopUpRefundNeedsAttention")
    void needsAttention(UUID topUpId, String walletDeclineReason);

    /** An operator paid the held refund back outside Stripe; {@code settlement} is their proof. */
    @ActivityMethod(name = "MarkTopUpRefundedManually")
    void refundedManually(UUID topUpId, ManualSettlement settlement);
}
