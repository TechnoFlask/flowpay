package io.github.technoflask.flowpay.platform;

import io.github.technoflask.flowpay.platform.Problems.Violation;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

/**
 * Spring's validation failures as the {@code errors} of a problem (ADR-0012): a body field is named
 * by its JSON Pointer, anything else by its parameter name.
 */
final class ValidationViolations {

    private ValidationViolations() {}

    /** {@code @Valid} on a request body or a model attribute. */
    static List<Violation> of(MethodArgumentNotValidException ex) {
        List<Violation> violations = new ArrayList<>();
        for (ObjectError error : ex.getAllErrors()) {
            violations.add(violation(error, ex.getParameter()));
        }
        return violations;
    }

    /** Constraints declared directly on controller method parameters. */
    static List<Violation> of(HandlerMethodValidationException ex) {
        List<Violation> violations = new ArrayList<>();
        for (ParameterValidationResult result : ex.getParameterValidationResults()) {
            violations.addAll(of(result));
        }
        return violations;
    }

    private static List<Violation> of(ParameterValidationResult result) {
        MethodParameter parameter = result.getMethodParameter();
        List<Violation> violations = new ArrayList<>();
        if (result instanceof ParameterErrors errors) {
            for (ObjectError error : errors.getAllErrors()) {
                violations.add(violation(error, parameter));
            }
            return violations;
        }
        result.getResolvableErrors()
                .forEach(
                        error ->
                                violations.add(
                                        Violation.atParameter(
                                                parameterName(parameter), detail(error))));
        return violations;
    }

    private static Violation violation(ObjectError error, MethodParameter parameter) {
        String field = error instanceof FieldError fieldError ? fieldError.getField() : "";
        if (parameter.hasParameterAnnotation(RequestBody.class)) {
            return Violation.atPointer(Violation.pointerFor(field), detail(error));
        }
        String name = field.isEmpty() ? parameterName(parameter) : field;
        return Violation.atParameter(name, detail(error));
    }

    /** Every constraint has a message; Spring's API still allows none. */
    private static String detail(MessageSourceResolvable error) {
        return Objects.requireNonNullElse(error.getDefaultMessage(), "is invalid");
    }

    /** Known since the build compiles with {@code -parameters}; the index is a fallback only. */
    private static String parameterName(MethodParameter parameter) {
        return Objects.requireNonNullElse(
                parameter.getParameterName(), "arg" + parameter.getParameterIndex());
    }
}
