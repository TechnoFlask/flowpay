package io.github.technoflask.flowpay.kyc.application.registry;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The Identity Registry: the simulator, configured from {@code flowpay.kyc.identity-registry}. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(IdentityRegistryProperties.class)
public class IdentityRegistryConfiguration {

    @Bean
    IdentityRegistry identityRegistry(IdentityRegistryProperties properties) {
        return new SimulatedIdentityRegistry(properties);
    }
}
