package io.github.technoflask.flowpay.kyc.application.registry;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Timeout and retry around the Identity Registry, from {@code
 * flowpay.kyc.identity-registry.resilience}. These absorb short blips only; longer outages are left
 * to the Kafka error handler, which retries the event and then sends it to the DLT.
 *
 * @param timeout how long one call may take
 * @param maxAttempts attempts in all, the first included
 * @param initialBackoff the wait before the second attempt
 * @param backoffMultiplier how much each later wait grows
 */
@ConfigurationProperties("flowpay.kyc.identity-registry.resilience")
public record RegistryResilienceProperties(
        Duration timeout, int maxAttempts, Duration initialBackoff, double backoffMultiplier) {

    public RegistryResilienceProperties {
        Objects.requireNonNull(timeout, "timeout");
        Objects.requireNonNull(initialBackoff, "initialBackoff");
        if (!timeout.isPositive() || !initialBackoff.isPositive()) {
            throw new IllegalArgumentException("The timeout and the backoff must be positive");
        }
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("At least one attempt");
        }
        if (backoffMultiplier < 1.0) {
            throw new IllegalArgumentException("The backoff multiplier must be at least 1");
        }
    }
}
