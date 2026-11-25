package io.github.technoflask.flowpay.platform.tracing;

import io.micrometer.observation.ObservationRegistry;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Bean;

/** Tracing helpers every service gets; see {@link SpanAttributes} and {@link TraceContexts}. */
@AutoConfiguration
public class TracingAutoConfiguration {

    @Bean
    SpanAttributes spanAttributes(
            ObjectProvider<Tracer> tracer, ObjectProvider<ObservationRegistry> observations) {
        return new SpanAttributes(tracer, new RootSpans(observations, tracer));
    }

    @Bean
    TraceContexts traceContexts(
            ObjectProvider<Tracer> tracer,
            ObjectProvider<Propagator> propagator,
            ObjectProvider<ObservationRegistry> observations) {
        return new TraceContexts(tracer, propagator, new RootSpans(observations, tracer));
    }
}
