package io.github.technoflask.flowpay.platform.tracing;

import io.micrometer.tracing.Tracer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Tracing helpers every service gets; see {@link SpanAttributes}. */
@AutoConfiguration
public class TracingAutoConfiguration {

    @Bean
    SpanAttributes spanAttributes(ObjectProvider<Tracer> tracer) {
        return new SpanAttributes(tracer);
    }
}
