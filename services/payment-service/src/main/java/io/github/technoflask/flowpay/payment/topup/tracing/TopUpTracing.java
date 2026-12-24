package io.github.technoflask.flowpay.payment.topup.tracing;

import io.github.technoflask.flowpay.payment.topup.persistence.TopUpTraceRepository;
import io.github.technoflask.flowpay.platform.tracing.SpanAttributes;
import io.github.technoflask.flowpay.platform.tracing.TraceContexts;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * How a Top-up's work is found in Tempo (S-25.1–S-25.3). The top-up's own trace runs from {@code
 * POST /v1/top-ups} through the workflow and its activities (Temporal's tracing interceptors carry
 * it); Stripe's webhooks arrive with traces of their own. Both carry {@value #TOP_UP_ID_ATTRIBUTE},
 * the search key, and a webhook's span links back to the top-up's trace.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class TopUpTracing {

    /** Find a Top-up's traces in Tempo by it: {@code { span.flowpay.top_up.id = "…" }}. */
    static final String TOP_UP_ID_ATTRIBUTE = "flowpay.top_up.id";

    private final TopUpTraceRepository traces;
    private final TraceContexts traceContexts;
    private final SpanAttributes spanAttributes;

    /** The request that created the Top-up: tag its span and remember its trace. */
    public void started(UUID topUpId) {
        spanAttributes.put(TOP_UP_ID_ATTRIBUTE, topUpId);
        @Nullable String traceparent = traceContexts.currentTraceparent();
        if (traceparent != null) {
            traces.save(topUpId, traceparent);
        }
    }

    /**
     * A webhook about the Top-up: tag its root span ({@code http post /webhooks/stripe}, the one a
     * person opens) and link it to the top-up's trace, if known.
     */
    public void provider(UUID topUpId) {
        spanAttributes.putOnRoot(TOP_UP_ID_ATTRIBUTE, topUpId);
        traces.find(topUpId).ifPresent(traceContexts::linkRootSpanTo);
    }
}
