package io.github.technoflask.flowpay.platform;

import io.github.technoflask.flowpay.platform.DatabaseFailureAnswers.Answer;
import io.github.technoflask.flowpay.platform.Problems.Violation;
import io.github.technoflask.flowpay.platform.authz.Decision.Deny;
import io.github.technoflask.flowpay.platform.authz.PolicyDeniedException;
import java.util.List;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * The fallback for every exception raised by a controller or the security filter chain. Spring
 * MVC's own exceptions keep Spring's status and safe default detail. Responses never include stack
 * traces, exception messages, SQL or constraint details.
 *
 * <p>Ordered last, so a service's own {@code @RestControllerAdvice} wins for any exception it
 * handles. Its helpers each have one job:
 *
 * <ul>
 *   <li>{@link DatabaseFailureAnswers}: constraint violations, lock failures and other database
 *       errors;
 *   <li>{@link ValidationViolations}: Spring's validation failures as a problem's {@code errors};
 *   <li>{@link PlatformProblems}: the problems this handler answers with.
 * </ul>
 *
 * {@link ProblemDetailStamper} then stamps every problem written with its {@code traceId}.
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class PlatformExceptionHandler extends ResponseEntityExceptionHandler {

    private final DatabaseFailureAnswers databaseFailures;

    @ExceptionHandler(AuthenticationException.class)
    @Nullable ResponseEntity<Object> handleAuthentication(
            AuthenticationException ex, WebRequest request) {
        return respond(
                ex,
                Problems.of(
                        HttpStatus.UNAUTHORIZED,
                        "UNAUTHENTICATED",
                        "A valid bearer token is required."),
                request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    @Nullable ResponseEntity<Object> handleAccessDenied(
            AccessDeniedException ex, WebRequest request) {
        return respond(ex, PlatformProblems.forbidden(PlatformProblems.ACCESS_DENIED), request);
    }

    /**
     * ADR-0010: a concealed Deny looks exactly like a missing resource; a forbidden one says why.
     */
    @ExceptionHandler(PolicyDeniedException.class)
    @Nullable ResponseEntity<Object> handlePolicyDenied(
            PolicyDeniedException ex, WebRequest request) {
        Deny deny = ex.deny();
        ProblemDetail problem =
                switch (deny.exposure()) {
                    case CONCEAL -> Problems.notFound();
                    case FORBID -> PlatformProblems.forbidden(deny.reason());
                };
        return respond(ex, problem, request);
    }

    /** A database failure is answered by its kind; anything else is a logged 500. */
    @ExceptionHandler(Exception.class)
    @Nullable ResponseEntity<Object> handleUnexpected(Exception ex, WebRequest request) {
        // Not Optional.map: respond() is null once the response is committed, and map would
        // turn that into "no answer" and log a database failure as unhandled.
        Optional<Answer> answer = databaseFailures.answer(ex);
        if (answer.isPresent()) {
            return respond(ex, answer.get().problem(), answer.get().headers(), request);
        }
        log.error("Unhandled exception", ex);
        return respond(ex, PlatformProblems.internalError(), request);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        return validationFailed(ex, ValidationViolations.of(ex), request);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        return validationFailed(ex, ValidationViolations.of(ex), request);
    }

    private @Nullable ResponseEntity<Object> validationFailed(
            Exception ex, List<Violation> violations, WebRequest request) {
        ProblemDetail problem = PlatformProblems.validationFailed();
        problem.setProperty(Problems.ERRORS, violations);
        return respond(ex, problem, request);
    }

    private @Nullable ResponseEntity<Object> respond(
            Exception ex, ProblemDetail problem, WebRequest request) {
        return respond(ex, problem, new HttpHeaders(), request);
    }

    /** Null, as in Spring's handlers, when the response is already committed: nothing to write. */
    private @Nullable ResponseEntity<Object> respond(
            Exception ex, ProblemDetail problem, HttpHeaders headers, WebRequest request) {
        return handleExceptionInternal(
                ex, problem, headers, HttpStatusCode.valueOf(problem.getStatus()), request);
    }
}
