package io.github.technoflask.flowpay.reporting.summary.usecase;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
class SummaryUseCaseConfiguration {

    /** UTC; the summary converts to India's days itself. Tests replace it. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
