package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentStatus;
import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;
import java.util.UUID;

/**
 * The payment provider's side of a Top-up, as activities. Kept apart from {@link TopUpActivities}
 * so a failed database write is retried without calling Stripe again (S-19.5).
 */
@ActivityInterface
public interface PaymentActivities {

    /**
     * Idempotent on the top-up id: a retry gets the same PaymentIntent.
     *
     * @param amount a plain decimal string in {@code currency}'s scale
     */
    @ActivityMethod(name = "CreatePaymentIntent")
    PaymentIntent createPaymentIntent(UUID topUpId, String amount, String currency);

    /** Asks Stripe to cancel, and returns its status afterwards: Stripe decides (S-18.10). */
    @ActivityMethod(name = "CancelPaymentIntent")
    PaymentStatus cancelPaymentIntent(String paymentIntentId);

    /** The PaymentIntent's status now, from Stripe (S-20.4). */
    @ActivityMethod(name = "GetPaymentStatus")
    PaymentStatus paymentStatus(String paymentIntentId);
}
