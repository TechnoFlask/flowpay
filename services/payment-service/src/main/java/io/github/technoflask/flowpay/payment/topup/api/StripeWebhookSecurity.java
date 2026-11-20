package io.github.technoflask.flowpay.payment.topup.api;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * The one path that takes no bearer token (S-16.10): Stripe can't hold a Keycloak token, so the
 * webhook is authenticated by Stripe's signature instead, checked in the handler before anything
 * else. Matched before the platform's chain, which requires a token for everything else.
 */
@Configuration(proxyBeanMethods = false)
class StripeWebhookSecurity {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    SecurityFilterChain stripeWebhookFilterChain(HttpSecurity http) throws Exception {
        return http.securityMatcher(StripeWebhookController.PATH)
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No cookies or browser session here either: nothing for CSRF to protect.
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }
}
