package io.github.technoflask.flowpay.kyc.application.registry;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The Identity Registry: the simulator from {@code flowpay.kyc.identity-registry.simulator}, behind
 * the timeout and retry from {@code flowpay.kyc.identity-registry.resilience}.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({
    IdentityRegistryProperties.class,
    RegistryResilienceProperties.class
})
public class IdentityRegistryConfiguration {

    @Bean
    ResilientIdentityRegistry identityRegistry(
            IdentityRegistryProperties simulator, RegistryResilienceProperties resilience) {
        return new ResilientIdentityRegistry(new SimulatedIdentityRegistry(simulator), resilience);
    }
}
