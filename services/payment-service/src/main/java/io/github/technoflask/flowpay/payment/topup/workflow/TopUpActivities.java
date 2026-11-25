package io.github.technoflask.flowpay.payment.topup.workflow;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;
import java.util.UUID;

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
}
