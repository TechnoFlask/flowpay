package io.github.technoflask.flowpay.platform.tracing;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.otel.bridge.OtelSpan;
import io.micrometer.tracing.propagation.Propagator;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.TraceFlags;
import io.opentelemetry.api.trace.TraceState;
import io.opentelemetry.context.Context;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;

/**
 * A trace's W3C {@code traceparent}, kept so later work can find its way back to it:
 *
 * <ul>
 *   <li>{@link #currentTraceparent()}: the current span's, to store (the outbox's column, a
 *       payment's trace row);
 *   <li>{@link #linkRootSpanTo(String)}: a span link from this service's root span to a stored one,
 *       for work that a trace caused but didn't run inside it, such as a provider's webhook
 *       arriving with a trace of its own.
 * </ul>
 *
 * <p>Both do nothing without tracing or an active span, so callers need not check.
 */
@RequiredArgsConstructor
@Slf4j
public class TraceContexts {

    /** {@code version-traceid-spanid-flags}, as W3C Trace Context writes it. */
    private static final Pattern TRACEPARENT =
            Pattern.compile("^00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})$");

    private final ObjectProvider<Tracer> tracer;
    private final ObjectProvider<Propagator> propagator;
    private final RootSpans rootSpans;

    /** The current span's {@code traceparent}, or null without an active span. */
    public @Nullable String currentTraceparent() {
        Tracer currentTracer = tracer.getIfAvailable();
        Propagator currentPropagator = propagator.getIfAvailable();
        if (currentTracer == null || currentPropagator == null) {
            return null;
        }
        Span span = currentTracer.currentSpan();
        if (span == null) {
            return null;
        }
        Map<String, String> carrier = new HashMap<>();
        // The setter's carrier argument is nullable in Micrometer's API; ours never is.
        currentPropagator.inject(
                span.context(), carrier, (ignored, key, value) -> carrier.put(key, value));
        return carrier.get("traceparent");
    }

    /**
     * Links the root of this service's part of the trace (see {@link RootSpans}, the span a person
     * opens first) to the span a stored {@code traceparent} names: "caused by", not "child of". An
     * unreadable value is logged and skipped: a missing link must never fail the work it decorates.
     */
    public void linkRootSpanTo(String traceparent) {
        Matcher parts = TRACEPARENT.matcher(traceparent);
        if (!parts.matches()) {
            log.warn("Not a traceparent, no span link: {}", traceparent);
            return;
        }
        SpanContext linked =
                SpanContext.createFromRemoteParent(
                        parts.group(1),
                        parts.group(2),
                        TraceFlags.fromHex(parts.group(3), 0),
                        TraceState.getDefault());
        Span root = rootSpans.current();
        if (root == null) {
            return;
        }
        // Micrometer's Span can't take a link once started; OpenTelemetry's can. The bridge may
        // wrap the SDK span in one whose addLink is the API's no-op default, but storing it in a
        // Context stores the SDK span itself, so read it back from there.
        io.opentelemetry.api.trace.Span otelRoot =
                io.opentelemetry.api.trace.Span.fromContext(
                        OtelSpan.toOtel(root).storeInContext(Context.root()));
        if (linked.isValid() && otelRoot.getSpanContext().isValid()) {
            otelRoot.addLink(linked);
        }
    }
}
