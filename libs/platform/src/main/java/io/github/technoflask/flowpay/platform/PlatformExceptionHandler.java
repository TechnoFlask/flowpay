package io.github.technoflask.flowpay.platform;

import io.github.technoflask.flowpay.platform.Problems.Violation;
import io.github.technoflask.flowpay.platform.authz.Decision.Deny;
import io.github.technoflask.flowpay.platform.authz.PolicyDeniedException;
import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * The fallback for every exception raised by a controller or the security filter chain. Spring
 * MVC's own exceptions keep Spring's status and safe default detail. Responses never include stack
 * traces, exception messages, SQL or constraint details.
 *
 * <p>Ordered last, so a service's own {@code @RestControllerAdvice} wins for any exception it
 * handles. That is where ADR-0007's constraint-violation categories plug in. Until a service
 * registers them, a constraint violation is an unexpected exception here: 500, logged in full.
 *
 * <p>As a {@link ResponseBodyAdvice} it also stamps every ProblemDetail written, whichever handler
 * built it, with the {@code traceId} and a default {@code code} and {@code type}.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class PlatformExceptionHandler extends ResponseEntityExceptionHandler
        implements ResponseBodyAdvice<Object> {

    private static final Logger log = LoggerFactory.getLogger(PlatformExceptionHandler.class);

    private final ObjectProvider<Tracer> tracer;

    PlatformExceptionHandler(ObjectProvider<Tracer> tracer) {
        this.tracer = tracer;
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<Object> handleAuthentication(AuthenticationException ex, WebRequest request) {
        return respond(
                ex,
                Problems.of(
                        HttpStatus.UNAUTHORIZED,
                        "UNAUTHENTICATED",
                        "A valid bearer token is required."),
                request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<Object> handleAccessDenied(AccessDeniedException ex, WebRequest request) {
        return respond(
                ex,
                Problems.of(
                        HttpStatus.FORBIDDEN,
                        "ACCESS_DENIED",
                        "You are not allowed to perform this action."),
                request);
    }

    /**
     * ADR-0010: a concealed Deny looks exactly like a missing resource; a forbidden one says why.
     */
    @ExceptionHandler(PolicyDeniedException.class)
    ResponseEntity<Object> handlePolicyDenied(PolicyDeniedException ex, WebRequest request) {
        Deny deny = ex.deny();
        ProblemDetail problem =
                switch (deny.exposure()) {
                    case CONCEAL -> Problems.notFound();
                    case FORBID ->
                            Problems.of(
                                    HttpStatus.FORBIDDEN,
                                    deny.reason(),
                                    "You are not allowed to perform this action.");
                };
        return respond(ex, problem, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        log.error("Unhandled exception", ex);
        return respond(
                ex,
                Problems.of(
                        HttpStatus.INTERNAL_SERVER_ERROR,
                        "INTERNAL_ERROR",
                        "An unexpected error occurred. Quote the traceId when reporting it."),
                request);
    }

    /** {@code @Valid} on a request body or a model attribute. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        List<Violation> violations = new ArrayList<>();
        for (ObjectError error : ex.getAllErrors()) {
            violations.add(violation(error, ex.getParameter()));
        }
        return validationFailed(ex, violations, request);
    }

    /** Constraints declared directly on controller method parameters. */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        List<Violation> violations = new ArrayList<>();
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            MethodParameter parameter = result.getMethodParameter();
            if (result instanceof ParameterErrors errors) {
                errors.getAllErrors().forEach(error -> violations.add(violation(error, parameter)));
            } else {
                result.getResolvableErrors()
                        .forEach(
                                error ->
                                        violations.add(
                                                Violation.atParameter(
                                                        parameter.getParameterName(),
                                                        error.getDefaultMessage())));
            }
        }
        return validationFailed(ex, violations, request);
    }

    @Override
    public boolean supports(
            MethodParameter returnType, Class<? extends HttpMessageConverter<?>> converterType) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(
            Object body,
            MethodParameter returnType,
            MediaType selectedContentType,
            Class<? extends HttpMessageConverter<?>> selectedConverterType,
            ServerHttpRequest request,
            ServerHttpResponse response) {
        if (body instanceof ProblemDetail problem) {
            Problems.fillDefaults(problem);
            Tracer current = tracer.getIfAvailable();
            Span span = current == null ? null : current.currentSpan();
            if (span != null && !span.context().traceId().isEmpty()) {
                problem.setProperty(Problems.TRACE_ID, span.context().traceId());
            }
        }
        return body;
    }

    private static Violation violation(ObjectError error, MethodParameter parameter) {
        String field = error instanceof FieldError fieldError ? fieldError.getField() : "";
        if (parameter.hasParameterAnnotation(RequestBody.class)) {
            return Violation.atPointer(Violation.pointerFor(field), error.getDefaultMessage());
        }
        String name = field.isEmpty() ? parameter.getParameterName() : field;
        return Violation.atParameter(name, error.getDefaultMessage());
    }

    /** 422, not 400: the request was well-formed, but its content broke a rule (ADR-0007). */
    private ResponseEntity<Object> validationFailed(
            Exception ex, List<Violation> violations, WebRequest request) {
        ProblemDetail problem =
                Problems.of(
                        HttpStatus.UNPROCESSABLE_CONTENT,
                        "VALIDATION_FAILED",
                        "The request is not valid.");
        problem.setProperty(Problems.ERRORS, violations);
        return respond(ex, problem, request);
    }

    private ResponseEntity<Object> respond(
            Exception ex, ProblemDetail problem, WebRequest request) {
        return handleExceptionInternal(
                ex,
                problem,
                new HttpHeaders(),
                HttpStatusCode.valueOf(problem.getStatus()),
                request);
    }
}
