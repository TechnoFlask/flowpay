package io.github.technoflask.flowpay.payment.stripe;

import com.stripe.StripeClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StripeProperties.class)
@Slf4j
class StripeConfiguration {

    private static final String UNCONFIGURED_KEY = "sk_unconfigured";

    /**
     * Retries are Temporal's job, visible in its UI and bounded by its policy, so the SDK makes one
     * attempt. Timeouts stay under the activity's 10 s start-to-close, so a slow Stripe fails the
     * attempt instead of outliving it.
     */
    @Bean
    StripeClient stripeClient(StripeProperties properties) {
        if (!properties.isConfigured()) {
            log.warn("flowpay.stripe.secret-key is not set: Stripe calls will be refused");
        }
        // The SDK refuses to build without a key; unconfigured, the gateway never sends one.
        return StripeClient.builder()
                .setApiKey(properties.isConfigured() ? properties.secretKey() : UNCONFIGURED_KEY)
                .setApiBase(properties.apiBase())
                .setMaxNetworkRetries(0)
                .setConnectTimeout(3_000)
                .setReadTimeout(8_000)
                .build();
    }
}
