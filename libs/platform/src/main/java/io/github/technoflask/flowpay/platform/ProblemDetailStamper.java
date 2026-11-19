package io.github.technoflask.flowpay.platform;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.MethodParameter;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/**
 * Stamps every ProblemDetail written, whichever handler or controller built it, with the request's
 * {@code traceId} and a default {@code code} and {@code type} (ADR-0012). Problems built anywhere
 * therefore look the same on the wire.
 */
@RestControllerAdvice
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ProblemDetailStamper implements ResponseBodyAdvice<Object> {

    private final ObjectProvider<Tracer> tracer;

    @Override
    public boolean supports(
            MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public @Nullable Object beforeBodyWrite(
            @Nullable Object body,
            MethodParameter returnType,
            MediaType selectedContentType,
            Class<? extends HttpMessageConverter<?>> selectedConverterType,
            ServerHttpRequest request,
            ServerHttpResponse response) {
        if (body instanceof ProblemDetail problem) {
            Problems.fillDefaults(problem);
            currentTraceId().ifPresent(id -> problem.setProperty(Problems.TRACE_ID, id));
        }
        return body;
    }

    /** The active span's trace id; empty without tracing or outside a span. */
    private Optional<String> currentTraceId() {
        Tracer current = tracer.getIfAvailable();
        Span span = current == null ? null : current.currentSpan();
        if (span == null || span.context().traceId().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(span.context().traceId());
    }
}
