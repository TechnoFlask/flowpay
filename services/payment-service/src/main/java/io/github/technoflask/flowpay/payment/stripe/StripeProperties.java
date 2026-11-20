package io.github.technoflask.flowpay.payment.stripe;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param secretKey Stripe's API key: a test-mode {@code sk_test_…} locally, from {@code
 *     STRIPE_SECRET_KEY}, never committed (S-19.9). Blank means not configured: every Stripe call
 *     is then refused, and nothing else breaks
 * @param webhookSecret the endpoint's signing secret ({@code whsec_…}), from {@code
 *     STRIPE_WEBHOOK_SECRET}, never committed. Blank means every webhook is answered 500, so Stripe
 *     retries until it is set
 * @param webhookTolerance how old a webhook's signed timestamp may be (S-16.10): an older one is
 *     refused as a replay. Stripe's own default
 * @param apiBase Stripe's API root; tests point it at a local stub
 */
@ConfigurationProperties("flowpay.stripe")
public record StripeProperties(
        @DefaultValue("") String secretKey,
        @DefaultValue("") String webhookSecret,
        @DefaultValue("5m") Duration webhookTolerance,
        @DefaultValue("https://api.stripe.com") String apiBase) {

    public boolean isConfigured() {
        return !secretKey.isBlank();
    }

    public boolean isWebhookConfigured() {
        return !webhookSecret.isBlank();
    }
}
