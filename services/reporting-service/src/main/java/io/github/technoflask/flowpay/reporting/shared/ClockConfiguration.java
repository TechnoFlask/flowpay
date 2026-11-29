package io.github.technoflask.flowpay.reporting.shared;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The service's one clock, for every module that needs the time now. */
@Configuration(proxyBeanMethods = false)
class ClockConfiguration {

    /** UTC; whoever needs India's days converts with {@link Days#ZONE}. Tests replace it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
