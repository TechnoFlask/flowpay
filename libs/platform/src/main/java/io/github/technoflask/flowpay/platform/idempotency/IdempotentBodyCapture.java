package io.github.technoflask.flowpay.platform.idempotency;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Type;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.mvc.method.annotation.RequestBodyAdviceAdapter;

/**
 * Keeps the raw body of an {@link Idempotent} request for its hash. Spring MVC consumes the body
 * stream while binding {@code @RequestBody}, before the method (and the interceptor around it)
 * runs, so the bytes are read here first, kept as a request attribute, and handed on to the
 * converter. Only {@link Idempotent} methods are touched. MVC skips this for an empty body; the
 * interceptor then hashes an empty one.
 */
@ControllerAdvice
class IdempotentBodyCapture extends RequestBodyAdviceAdapter {

    static final String BODY_ATTRIBUTE = IdempotentBodyCapture.class.getName() + ".body";

    /** The body this request's {@link #beforeBodyRead} kept, or an empty one if MVC skipped it. */
    static byte[] capturedBody() {
        Object body =
                RequestContextHolder.currentRequestAttributes()
                        .getAttribute(BODY_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        return body instanceof byte[] bytes ? bytes : new byte[0];
    }

    @Override
    public boolean supports(
            MethodParameter methodParameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType) {
        return methodParameter.hasMethodAnnotation(Idempotent.class);
    }

    @Override
    public HttpInputMessage beforeBodyRead(
            HttpInputMessage inputMessage,
            MethodParameter parameter,
            Type targetType,
            Class<? extends HttpMessageConverter<?>> converterType)
            throws IOException {
        byte[] body;
        try (InputStream in = inputMessage.getBody()) {
            body = in.readAllBytes();
        }
        RequestContextHolder.currentRequestAttributes()
                .setAttribute(BODY_ATTRIBUTE, body, RequestAttributes.SCOPE_REQUEST);
        HttpHeaders headers = inputMessage.getHeaders();
        return new HttpInputMessage() {
            @Override
            public InputStream getBody() {
                return new ByteArrayInputStream(body);
            }

            @Override
            public HttpHeaders getHeaders() {
                return headers;
            }
        };
    }
}
