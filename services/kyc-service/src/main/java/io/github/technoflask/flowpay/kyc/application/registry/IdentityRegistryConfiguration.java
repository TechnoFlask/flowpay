package io.github.technoflask.flowpay.kyc.application.registry;

import io.github.resilience4j.retry.RetryRegistry;
import io.github.resilience4j.timelimiter.TimeLimiterRegistry;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The Identity Registry: the simulator from {@code flowpay.kyc.identity-registry.simulator}, behind
 * the Resilience4j starter's timeout and retry named {@link ResilientIdentityRegistry#NAME}.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IdentityRegistryProperties.class)
public class IdentityRegistryConfiguration {

    @Bean
    ResilientIdentityRegistry identityRegistry(
            IdentityRegistryProperties simulator,
            RetryRegistry retries,
            TimeLimiterRegistry timeLimiters) {
        return new ResilientIdentityRegistry(
                new SimulatedIdentityRegistry(simulator),
                retries.retry(ResilientIdentityRegistry.NAME),
                timeLimiters.timeLimiter(ResilientIdentityRegistry.NAME));
    }
}
