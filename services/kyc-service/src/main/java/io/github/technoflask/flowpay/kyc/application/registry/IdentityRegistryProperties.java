package io.github.technoflask.flowpay.kyc.application.registry;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The simulator's technical behaviour, from {@code flowpay.kyc.identity-registry.simulator}.
 * Outcomes are deterministic (see {@link SimulatedIdentityRegistry}); only latency and failures are
 * random.
 *
 * @param minLatency the shortest simulated response time
 * @param maxLatency the longest simulated response time
 * @param failureRate the chance, from 0 to 1, that a call fails as if the registry were down
 */
@ConfigurationProperties("flowpay.kyc.identity-registry.simulator")
public record IdentityRegistryProperties(
        Duration minLatency, Duration maxLatency, double failureRate) {

    public IdentityRegistryProperties {
        Objects.requireNonNull(minLatency, "minLatency");
        Objects.requireNonNull(maxLatency, "maxLatency");
        if (minLatency.isNegative() || maxLatency.compareTo(minLatency) < 0) {
            throw new IllegalArgumentException("Latency must be 0 <= min <= max");
        }
        if (!(failureRate >= 0.0 && failureRate <= 1.0)) {
            throw new IllegalArgumentException("The failure rate must be between 0 and 1");
        }
    }
}
