package io.github.technoflask.flowpay.platform.idempotency;

import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * The current request as idempotency sees it: whose it is, the key they sent, and the hash that
 * tells a retry from a different request under the same key.
 *
 * @param customerId the token's {@code sub}: keys are per Customer
 * @param hash {@link RequestHash} of the method, the target and the body
 */
record IdempotentRequest(UUID customerId, String key, byte[] hash) {

    static final String KEY_HEADER = "Idempotency-Key";

    /**
     * Reads the request on this thread.
     *
     * @throws org.springframework.web.ErrorResponseException a 400 if the key is missing or
     *     malformed
     * @throws IllegalStateException outside a web request or without a bearer token: an {@link
     *     Idempotent} endpoint was wired wrongly
     */
    static IdempotentRequest current() {
        HttpServletRequest request = currentServletRequest();
        String key = IdempotencyProblems.requireValidKey(request.getHeader(KEY_HEADER));
        byte[] hash =
                RequestHash.of(
                        request.getMethod(), target(request), IdempotentBodyCapture.capturedBody());
        return new IdempotentRequest(currentCustomerId(), key, hash);
    }

    /** The path with its query string, if any: {@code /v1/x?a=1}. */
    private static String target(HttpServletRequest request) {
        String query = request.getQueryString();
        return query == null ? request.getRequestURI() : request.getRequestURI() + "?" + query;
    }

    private static HttpServletRequest currentServletRequest() {
        RequestAttributes attributes = RequestContextHolder.currentRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servlet)) {
            throw new IllegalStateException("An @Idempotent method runs only in a web request");
        }
        return servlet.getRequest();
    }

    /** The token's {@code sub}, already checked to be a UUID (ADR-0009). */
    private static UUID currentCustomerId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            throw new IllegalStateException("An @Idempotent endpoint must require a bearer token");
        }
        return UUID.fromString(jwt.getSubject());
    }
}
