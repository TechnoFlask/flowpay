package io.github.technoflask.flowpay.gateway.routing;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Stripe's two webhook paths, the only ones the gateway forwards without a token. Stripe can't hold
 * a Keycloak token; payment-service checks its signature instead. Matched before the platform's
 * filter chain, which asks for a token on everything else.
 */
@Configuration(proxyBeanMethods = false)
class StripeWebhooks {

    static final String TOP_UPS = "/webhooks/stripe";
    static final String DISPUTES = "/webhooks/stripe/disputes";

    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    SecurityFilterChain stripeWebhooksFilterChain(HttpSecurity http) throws Exception {
        return http.securityMatcher(TOP_UPS, DISPUTES)
                .authorizeHttpRequests(requests -> requests.anyRequest().permitAll())
                .sessionManagement(
                        session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // No cookies or browser session here: nothing for CSRF to protect.
                .csrf(AbstractHttpConfigurer::disable)
                .build();
    }
}
