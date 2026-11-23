package io.github.technoflask.flowpay.payment.dispute.api;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * The dispute webhook takes no bearer token, like the top-up one: Stripe's signature is checked in
 * the handler instead. Matched before the platform's chain, which requires a token for everything
 * else.
 */
@Configuration(proxyBeanMethods = false)
class DisputeWebhookSecurity {

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    SecurityFilterChain stripeDisputeWebhookFilterChain(HttpSecurity http) throws Exception {
        return http.securityMatcher(DisputeWebhookController.PATH)
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No cookies or browser session here either: nothing for CSRF to protect.
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }
}
