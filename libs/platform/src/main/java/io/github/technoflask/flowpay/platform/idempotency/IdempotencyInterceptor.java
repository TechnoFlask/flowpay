package io.github.technoflask.flowpay.platform.idempotency;

import io.github.technoflask.flowpay.platform.idempotency.IdempotencyStore.StoredKey;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jooq.JSONB;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Runs an {@link Idempotent} controller method (#34, S-11.10). In one transaction:
 *
 * <ol>
 *   <li>set {@code lock_timeout} (ADR-0006);
 *   <li>delete the key if it has expired, so it counts as new;
 *   <li>claim the key ({@code INSERT … ON CONFLICT DO NOTHING}). A concurrent duplicate's
 *       uncommitted key makes this wait; once that commits, the claim fails;
 *   <li>claimed: run the method (the use case joins this transaction), store its response on the
 *       key, commit;
 *   <li>not claimed: the same hash replays the stored response, a different one is a 422.
 * </ol>
 *
 * Only committed outcomes are stored: an exception rolls the key back with everything else, and so
 * does a 5xx response or a transaction marked rollback-only, so the retry runs afresh. Validation
 * of the body happens before the method is called, so its 422 never reaches here.
 */
final class IdempotencyInterceptor implements MethodInterceptor {

    static final String KEY_HEADER = "Idempotency-Key";
    static final String REPLAYED_HEADER = "Idempotent-Replayed";

    /** The headers that describe the response itself; the rest belong to each delivery. */
    private static final String[] STORED_HEADERS = {HttpHeaders.CONTENT_TYPE, HttpHeaders.LOCATION};

    /** A claim that loses a race with the purge or an expired-key delete is tried once more. */
    private static final int CLAIM_ATTEMPTS = 2;

    private final IdempotencyStore store;
    private final TransactionTemplate transactions;
    private final JsonMapper jsonMapper;
    private final JsonMapper storedJsonReader;
    private final Clock clock;
    private final Duration keyTtl;
    private final Duration lockTimeout;

    /**
     * @param jsonMapper serialises stored bodies the way MVC writes them; it must have Spring's
     *     {@code ProblemDetail} mixin
     */
    IdempotencyInterceptor(
            IdempotencyStore store,
            PlatformTransactionManager transactionManager,
            JsonMapper jsonMapper,
            Clock clock,
            Duration keyTtl,
            Duration lockTimeout) {
        this.store = store;
        this.transactions = new TransactionTemplate(transactionManager);
        // INSERT … ON CONFLICT then SELECT relies on each statement seeing the latest commit; under
        // REPEATABLE READ the waiting duplicate would fail with a serialization error instead.
        this.transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.jsonMapper = jsonMapper;
        // Money is replayed exactly as stored: 100.50 stays 100.50, never a double.
        this.storedJsonReader =
                jsonMapper
                        .rebuild()
                        .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                        .enable(JsonNodeFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                        .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
                        .build();
        this.clock = clock;
        this.keyTtl = keyTtl;
        this.lockTimeout = lockTimeout;
    }

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        HttpServletRequest request = currentRequest();
        String key = IdempotencyProblems.requireValidKey(request.getHeader(KEY_HEADER));
        UUID customerId = currentCustomerId();
        String target =
                request.getQueryString() == null
                        ? request.getRequestURI()
                        : request.getRequestURI() + "?" + request.getQueryString();
        byte[] hash = RequestHash.of(request.getMethod(), target, capturedBody());
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            // The key must commit or roll back with the side effect, in a transaction we end.
            throw new IllegalTransactionStateException(
                    "An @Idempotent method must not be called inside a transaction");
        }
        try {
            return transactions.execute(
                    status -> {
                        try {
                            return run(invocation, status, customerId, key, hash);
                        } catch (RuntimeException | Error e) {
                            throw e;
                        } catch (Throwable e) {
                            throw new CheckedFailure(e);
                        }
                    });
        } catch (CheckedFailure e) {
            throw e.getCause();
        }
    }

    private Object run(
            MethodInvocation invocation,
            TransactionStatus status,
            UUID customerId,
            String key,
            byte[] hash)
            throws Throwable {
        store.setLockTimeout(lockTimeout);
        // Postgres keeps microseconds.
        OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        for (int attempt = 1; attempt <= CLAIM_ATTEMPTS; attempt++) {
            store.deleteIfExpired(customerId, key, now);
            if (store.claim(customerId, key, hash, now, keyTtl)) {
                return proceed(invocation, status, customerId, key);
            }
            Optional<StoredKey> stored = store.find(customerId, key);
            if (stored.isPresent()) {
                return replay(stored.get(), hash);
            }
            // Deleted between the claim and the read (expired meanwhile): claim again.
        }
        throw new IllegalStateException("The idempotency key could not be claimed or read");
    }

    private Object proceed(
            MethodInvocation invocation, TransactionStatus status, UUID customerId, String key)
            throws Throwable {
        Object result = invocation.proceed();
        if (!(result instanceof ResponseEntity<?> response)) {
            // The startup check makes this unreachable.
            throw new IllegalStateException("An @Idempotent method must return a ResponseEntity");
        }
        if (status.isRollbackOnly() && !response.getStatusCode().isError()) {
            // Something inside failed and was swallowed: the side effect is gone, so success would
            // be a lie. Nothing is stored and the retry runs afresh.
            throw new IllegalStateException(
                    "An @Idempotent method returned "
                            + response.getStatusCode().value()
                            + " but its transaction was rolled back");
        }
        if (response.getStatusCode().is5xxServerError() || status.isRollbackOnly()) {
            // Not a committed outcome: nothing to replay, the retry runs afresh.
            status.setRollbackOnly();
            return response;
        }
        store.saveResponse(
                customerId,
                key,
                (short) response.getStatusCode().value(),
                body(response.getBody()),
                headers(response));
        return response;
    }

    private Object replay(StoredKey stored, byte[] hash) {
        if (!MessageDigest.isEqual(stored.requestHash(), hash)) {
            throw IdempotencyProblems.reused();
        }
        if (stored.status() == null) {
            // ck_idempotency_key_response and the single transaction make this unreachable.
            throw new IllegalStateException("A committed idempotency key has no response");
        }
        HttpHeaders headers = new HttpHeaders();
        JsonNode storedHeaders = storedJsonReader.readTree(stored.headers().data());
        for (String name : STORED_HEADERS) {
            JsonNode value = storedHeaders.get(name);
            if (value != null && value.isString()) {
                headers.set(name, value.asString());
            }
        }
        headers.set(REPLAYED_HEADER, "true");
        HttpStatusCode status = HttpStatusCode.valueOf(stored.status());
        Object body =
                stored.body() == null ? null : storedJsonReader.readTree(stored.body().data());
        if (body instanceof ObjectNode node && isProblem(headers.getContentType())) {
            // Back to a ProblemDetail, so it gets this request's traceId like any other.
            body = problem(node, status);
        }
        return new ResponseEntity<>(body, headers, status);
    }

    private JSONB body(Object body) {
        return body == null ? null : JSONB.valueOf(jsonMapper.writeValueAsString(body));
    }

    private JSONB headers(ResponseEntity<?> response) {
        Map<String, String> stored = new LinkedHashMap<>();
        MediaType contentType = response.getHeaders().getContentType();
        if (contentType == null && response.getBody() != null) {
            // What MVC will write: problems as problem+json, the rest as JSON.
            contentType =
                    response.getBody() instanceof ProblemDetail
                            ? MediaType.APPLICATION_PROBLEM_JSON
                            : MediaType.APPLICATION_JSON;
        }
        if (contentType != null) {
            stored.put(HttpHeaders.CONTENT_TYPE, contentType.toString());
        }
        URI location = response.getHeaders().getLocation();
        if (location != null) {
            stored.put(HttpHeaders.LOCATION, location.toString());
        }
        return JSONB.valueOf(jsonMapper.writeValueAsString(stored));
    }

    private static boolean isProblem(MediaType contentType) {
        return contentType != null
                && MediaType.APPLICATION_PROBLEM_JSON.isCompatibleWith(contentType);
    }

    private ProblemDetail problem(ObjectNode node, HttpStatusCode status) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        for (Map.Entry<String, JsonNode> property : node.properties()) {
            String name = property.getKey();
            JsonNode value = property.getValue();
            switch (name) {
                case "status" -> {}
                case "type" -> problem.setType(URI.create(value.asString()));
                case "instance" -> problem.setInstance(URI.create(value.asString()));
                case "title" -> problem.setTitle(value.asString());
                case "detail" -> problem.setDetail(value.asString());
                // The replay gets its own traceId on the way out.
                case "traceId" -> {}
                // Plain Java values, as a handler would have set them: code is a String.
                default ->
                        problem.setProperty(
                                name, storedJsonReader.treeToValue(value, Object.class));
            }
        }
        return problem;
    }

    private static HttpServletRequest currentRequest() {
        RequestAttributes attributes = RequestContextHolder.currentRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes servlet)) {
            throw new IllegalStateException("An @Idempotent method runs only in a web request");
        }
        return servlet.getRequest();
    }

    private static byte[] capturedBody() {
        Object body =
                RequestContextHolder.currentRequestAttributes()
                        .getAttribute(
                                IdempotentBodyCapture.BODY_ATTRIBUTE,
                                RequestAttributes.SCOPE_REQUEST);
        return body instanceof byte[] bytes ? bytes : new byte[0];
    }

    /** The token's {@code sub}, already checked to be a UUID (ADR-0009). */
    private static UUID currentCustomerId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            throw new IllegalStateException("An @Idempotent endpoint must require a bearer token");
        }
        return UUID.fromString(jwt.getSubject());
    }

    /** Carries a checked exception out of the transaction callback, which rolls back on it. */
    private static final class CheckedFailure extends RuntimeException {
        CheckedFailure(Throwable cause) {
            super(cause);
        }
    }
}
