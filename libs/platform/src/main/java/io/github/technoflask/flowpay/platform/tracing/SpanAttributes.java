package io.github.technoflask.flowpay.platform.tracing;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Adds business IDs to the current span, so a trace can be found in Tempo by what it did, such as
 * {@code { span.flowpay.transfer.id = "…" }}, without handing a {@code traceId} to the client.
 *
 * <p>Unique IDs belong on traces and logs only, never on metric labels: each new label value is a
 * new time series.
 */
@RequiredArgsConstructor
public class SpanAttributes {

    private final ObjectProvider<Tracer> tracer;
    private final RootSpans rootSpans;

    /**
     * Sets the attribute on the current span. Does nothing without tracing or an active span, so
     * callers need not check.
     *
     * @param key namespaced and dotted, for example {@code flowpay.transfer.id}
     */
    public void put(String key, Object value) {
        Tracer current = tracer.getIfAvailable();
        if (current == null) {
            return;
        }
        Span span = current.currentSpan();
        if (span != null) {
            span.tag(key, String.valueOf(value));
        }
    }

    /**
     * Sets the attribute on the root of this service's part of the trace (see {@link RootSpans}),
     * the span a person opens first. Does nothing without tracing or an active span.
     *
     * @param key namespaced and dotted, for example {@code flowpay.top_up.id}
     */
    public void putOnRoot(String key, Object value) {
        Span root = rootSpans.current();
        if (root != null) {
            root.tag(key, String.valueOf(value));
        }
    }
}
