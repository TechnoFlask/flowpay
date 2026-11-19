package io.github.technoflask.flowpay.platform;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.net.URI;
import java.util.Map;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

/**
 * Builds RFC 9457 problem responses in FlowPay's shape: a stable {@code code}, a {@code type} URI
 * derived from it, and (added on the way out) the request's {@code traceId}. Service exception
 * handlers build their responses here, so clients branch on {@code code} and never parse {@code
 * detail}.
 */
public final class Problems {

    /** Problem types are identifiers, not documentation links. */
    public static final String TYPE_PREFIX = "urn:flowpay:problem:";

    public static final String CODE = "code";
    public static final String TRACE_ID = "traceId";
    public static final String ERRORS = "errors";

    /**
     * Problem codes are UPPER_SNAKE_CASE ({@code KYC_COOLDOWN}, {@code NOT_FOUND}): they start with
     * a letter, and words are joined by single underscores.
     */
    public static final Pattern CODE_FORMAT = Pattern.compile("[A-Z][A-Z0-9]*(_[A-Z0-9]+)*");

    private Problems() {}

    /**
     * @param code UPPER_SNAKE_CASE ({@link #CODE_FORMAT}), stable once published (clients branch on
     *     it)
     * @param detail safe to show a client: no stack traces, SQL, constraint names or row values
     */
    public static ProblemDetail of(HttpStatusCode status, String code, String detail) {
        if (!CODE_FORMAT.matcher(code).matches()) {
            throw new IllegalArgumentException("Problem code must be UPPER_SNAKE_CASE: " + code);
        }
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create(TYPE_PREFIX + code));
        problem.setProperty(CODE, code);
        return problem;
    }

    /**
     * The 404 for a missing resource. Services answer their own not-found with it too, so a
     * concealed Deny (ADR-0010) cannot be told apart from a resource that does not exist.
     */
    public static ProblemDetail notFound() {
        return of(HttpStatus.NOT_FOUND, "NOT_FOUND", "The resource was not found.");
    }

    /**
     * Gives problems built elsewhere (Spring's own, or a handler that skipped {@link #of}) a code
     * and type derived from the status: 404 becomes {@code NOT_FOUND}, an unknown 599 becomes
     * {@code HTTP_599}.
     */
    static void fillDefaults(ProblemDetail problem) {
        Map<String, Object> properties = problem.getProperties();
        Object code = properties == null ? null : properties.get(CODE);
        if (!(code instanceof String)) {
            HttpStatus status = HttpStatus.resolve(problem.getStatus());
            code = status == null ? "HTTP_" + problem.getStatus() : status.name();
            problem.setProperty(CODE, code);
        }
        URI type = problem.getType();
        if (type == null || "about:blank".equals(type.toString())) {
            problem.setType(URI.create(TYPE_PREFIX + code));
        }
    }

    /**
     * One entry of a validation problem's {@code errors[]}. {@code pointer} is a JSON Pointer into
     * the request body, as a URI fragment (RFC 9457 §3); {@code parameter} names a query or path
     * parameter. Exactly one of the two is set.
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Violation(String detail, @Nullable String pointer, @Nullable String parameter) {

        public static Violation atPointer(String pointer, String detail) {
            return new Violation(detail, pointer, null);
        }

        public static Violation atParameter(String parameter, String detail) {
            return new Violation(detail, null, parameter);
        }

        /** {@code items[0].amount} becomes {@code #/items/0/amount}. */
        public static String pointerFor(String fieldPath) {
            StringBuilder pointer = new StringBuilder("#");
            for (String segment : fieldPath.replaceAll("\\[([^]]*)]", ".$1").split("\\.")) {
                if (!segment.isEmpty()) {
                    pointer.append('/').append(segment.replace("~", "~0").replace("/", "~1"));
                }
            }
            return pointer.toString();
        }
    }
}
