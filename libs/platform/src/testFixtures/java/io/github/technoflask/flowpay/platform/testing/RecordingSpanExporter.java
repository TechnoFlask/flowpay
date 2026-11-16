package io.github.technoflask.flowpay.platform.testing;

import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.common.CompletableResultCode;
import io.opentelemetry.sdk.trace.data.SpanData;
import io.opentelemetry.sdk.trace.export.SpanExporter;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Keeps every finished span in memory, for tests that check what a trace contains. Declare it as a
 * bean in a test with {@code @AutoConfigureTracing}: Boot exports spans to every {@link
 * SpanExporter} bean. Export is batched, so await the span rather than expecting it at once.
 */
public final class RecordingSpanExporter implements SpanExporter {

    private final List<SpanData> spans = new CopyOnWriteArrayList<>();

    /** The finished spans of one trace, in the order they were exported. */
    public List<SpanData> spansOf(String traceId) {
        return spans.stream().filter(span -> span.getTraceId().equals(traceId)).toList();
    }

    /** The finished spans whose string attribute {@code key} has this value. */
    public List<SpanData> spansWith(String key, String value) {
        AttributeKey<String> attribute = AttributeKey.stringKey(key);
        return spans.stream()
                .filter(span -> value.equals(span.getAttributes().get(attribute)))
                .toList();
    }

    @Override
    public CompletableResultCode export(Collection<SpanData> batch) {
        spans.addAll(batch);
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode flush() {
        return CompletableResultCode.ofSuccess();
    }

    @Override
    public CompletableResultCode shutdown() {
        return CompletableResultCode.ofSuccess();
    }
}
