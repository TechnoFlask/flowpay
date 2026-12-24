package io.github.technoflask.flowpay.payment.shared;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The one Clock every feature reads "now" from. */
@Configuration(proxyBeanMethods = false)
class ClockConfiguration {

    /** UTC. Tests replace it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
