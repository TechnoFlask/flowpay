package io.github.technoflask.flowpay.payment.stripe;

import com.stripe.StripeClient;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** The client the service itself builds, for the adapters' tests against a faked Stripe. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class StripeTestClient {

    public static StripeClient of(StripeProperties properties) {
        return new StripeConfiguration().stripeClient(properties);
    }
}
