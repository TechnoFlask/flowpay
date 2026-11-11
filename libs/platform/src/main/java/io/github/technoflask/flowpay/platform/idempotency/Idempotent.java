package io.github.technoflask.flowpay.platform.idempotency;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Makes a money-moving POST idempotent (#34, S-11.10): the client must send an {@code
 * Idempotency-Key}, and a retry with the same key gets the first response back, with {@code
 * Idempotent-Replayed: true}, instead of running again.
 *
 * <pre>{@code
 * @Idempotent
 * @PostMapping("/transfers")
 * ResponseEntity<TransferResponse> send(@CurrentCustomerId UUID customerId, @RequestBody ...) { ... }
 * }</pre>
 *
 * <p>The method runs in a transaction the platform opens, whose first write is the key row; the use
 * case's {@code @Transactional} joins it. The response is written to the key row at the end of that
 * transaction, so a stored response always comes with the side effect it describes, and a rollback
 * (any exception: a 404, a 500, a lock timeout) leaves no key behind, so a retry runs afresh.
 *
 * <p>So the rule for what is stored is "the request committed a fact": every response the method
 * returns normally is stored, a 2xx and a 4xx alike. Return a 4xx {@code ResponseEntity} only for a
 * committed business outcome (a Declined Transfer); throw for anything that should not stick. A 5xx
 * is never stored, and a success returned from a transaction something inside marked rollback-only
 * becomes a 500.
 *
 * <ul>
 *   <li>A missing or malformed key: 400 ({@code IDEMPOTENCY_KEY_MISSING}, {@code
 *       IDEMPOTENCY_KEY_INVALID}). A key is 1 to 255 printable ASCII characters, no spaces; our
 *       clients send a UUID. The body is bound and validated first, so an invalid body is a 422
 *       {@code VALIDATION_FAILED} with or without a key, and claims nothing.
 *   <li>The same key with another method, path (query string included) or body: 422 ({@code
 *       IDEMPOTENCY_KEY_REUSED}). Bodies are compared by meaning: key order, whitespace and number
 *       spelling don't count.
 *   <li>The same key while the first request is still running: the duplicate waits for it, then
 *       replays its response, or runs afresh if it rolled back. A wait past {@code
 *       flowpay.idempotency.lock-timeout} is a 503 with {@code Retry-After}.
 *   <li>Keys are per Customer and expire after {@code flowpay.idempotency.key-ttl}; an expired key
 *       is a new request.
 * </ul>
 *
 * <p>The method must be a POST mapping that returns a {@code ResponseEntity} with a JSON body (a
 * record, {@code Map}, {@code ProblemDetail} or none), in a controller Spring can proxy (not
 * final), and the service must set {@code flowpay.idempotency.key-ttl} and have the {@code
 * idempotency_key} table. Startup fails otherwise. The stored body is serialised by the service's
 * {@code JsonMapper}, so {@code @JsonView} is not supported.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Idempotent {}
