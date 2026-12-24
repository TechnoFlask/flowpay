package io.github.technoflask.flowpay.platform.temporal;

import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;

/**
 * What every service with a Temporal worker gets: {@link StuckActivityAlerts}, which Temporal's own
 * auto-configuration adds to the workers. Without the Temporal SDK this backs off; the condition
 * names the class as a string, so it is checked before any Temporal type here is loaded.
 */
@ConditionalOnClass(name = "io.temporal.common.interceptors.WorkerInterceptor")
@AutoConfiguration(
        beforeName = "io.temporal.spring.boot.autoconfigure.RootNamespaceAutoConfiguration")
public class TemporalAutoConfiguration {

    @Bean
    StuckActivityAlerts stuckActivityAlerts(ObjectProvider<Clock> clock) {
        return new StuckActivityAlerts(clock.getIfAvailable(Clock::systemUTC));
    }
}
