package io.github.technoflask.flowpay.kyc.shared;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The service's one clock, for every module that needs the time now. */
@Configuration(proxyBeanMethods = false)
class ClockConfiguration {

    /** UTC; the use cases convert to India's date where it matters. Tests replace it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
