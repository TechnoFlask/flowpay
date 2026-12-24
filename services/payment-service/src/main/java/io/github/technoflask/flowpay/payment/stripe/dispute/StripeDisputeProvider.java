package io.github.technoflask.flowpay.payment.stripe.dispute;

import com.stripe.StripeClient;
import com.stripe.model.Dispute;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeProvider;
import io.github.technoflask.flowpay.payment.stripe.StripeCalls;
import io.github.technoflask.flowpay.payment.stripe.StripeDisputeStatuses;
import io.github.technoflask.flowpay.payment.stripe.StripeProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@link DisputeProvider} on Stripe: one read of the dispute object, its status mapped the same way
 * as a webhook's ({@link StripeDisputeStatuses}).
 */
@Component
@RequiredArgsConstructor
class StripeDisputeProvider implements DisputeProvider {

    private final StripeClient stripe;
    private final StripeProperties properties;

    @Override
    public Reported fetch(String disputeId) {
        Dispute dispute =
                StripeCalls.call(
                        properties,
                        () -> stripe.v1().disputes().retrieve(disputeId),
                        RejectedException::new);
        return new Reported(
                StripeDisputeStatuses.ours(dispute.getStatus()),
                String.valueOf(dispute.getStatus()));
    }
}
