package io.github.technoflask.flowpay.platform.tracing;

import io.micrometer.observation.Observation;
import io.micrometer.observation.ObservationRegistry;
import io.micrometer.observation.ObservationView;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.handler.TracingObservationHandler.TracingContext;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;

/**
 * The span a person opens first in Tempo: the root of this service's part of the trace, such as a
 * request's {@code http post …} span, rather than whichever child happens to be current (Spring
 * Security's {@code secured request}, inside a controller).
 *
 * <p>Found by walking the current Observation up to its first ancestor and taking that one's span.
 * Without an Observation (a Temporal activity, whose spans Temporal's interceptor starts itself),
 * or one without a span, it is the current span.
 */
@RequiredArgsConstructor
class RootSpans {

    private final ObjectProvider<ObservationRegistry> observations;
    private final ObjectProvider<Tracer> tracer;

    /** The root span here, or null without tracing or an active span. */
    @Nullable Span current() {
        ObservationRegistry registry = observations.getIfAvailable();
        Observation current = registry == null ? null : registry.getCurrentObservation();
        if (current != null) {
            ObservationView root = current;
            for (ObservationView parent = root.getContextView().getParentObservation();
                    parent != null;
                    parent = parent.getContextView().getParentObservation()) {
                root = parent;
            }
            TracingContext tracing = root.getContextView().get(TracingContext.class);
            if (tracing != null && tracing.getSpan() != null) {
                return tracing.getSpan();
            }
        }
        Tracer currentTracer = tracer.getIfAvailable();
        return currentTracer == null ? null : currentTracer.currentSpan();
    }
}
