package io.github.technoflask.flowpay.gateway.limits;

import io.github.bucket4j.TimeMeter;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.web.servlet.HandlerExceptionResolver;

/** Puts the limits in place. {@link LimitByAddress} is a bean of its own. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RequestsPerMinute.class)
class RateLimits {

    @Bean
    RequestCounts requestCounts(RequestsPerMinute sizes) {
        return new RequestCounts(sizes, TimeMeter.SYSTEM_NANOTIME);
    }

    /**
     * Spring Security applies this to every filter chain, for tokens and for browser sessions. The
     * caller is known by then, and a refused staff path hasn't been audited yet, so repeating one
     * can't flood the audit log.
     */
    @Bean
    Customizer<HttpSecurity> limitByCustomer(
            RequestCounts counts,
            @Qualifier("handlerExceptionResolver") HandlerExceptionResolver exceptionResolver) {
        return http ->
                http.addFilterBefore(
                        new LimitByCustomer(counts, exceptionResolver), AuthorizationFilter.class);
    }
}
