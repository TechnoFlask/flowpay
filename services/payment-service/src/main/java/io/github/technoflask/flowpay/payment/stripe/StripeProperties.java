package io.github.technoflask.flowpay.payment.stripe;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param secretKey Stripe's API key: a test-mode {@code sk_test_…} locally, from {@code
 *     STRIPE_SECRET_KEY}, never committed (S-19.9). Blank means not configured: every Stripe call
 *     is then refused, and nothing else breaks
 * @param apiBase Stripe's API root; tests point it at a local stub
 */
@ConfigurationProperties("flowpay.stripe")
public record StripeProperties(
        @DefaultValue("") String secretKey,
        @DefaultValue("https://api.stripe.com") String apiBase) {

    public boolean isConfigured() {
        return !secretKey.isBlank();
    }
}
