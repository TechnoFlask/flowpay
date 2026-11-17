package io.github.technoflask.flowpay.platform.idempotency;

import io.github.technoflask.flowpay.platform.idempotency.IdempotencyStore.StoredKey;
import io.github.technoflask.flowpay.platform.idempotency.StoredResponseCodec.StoredResponse;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jooq.JSONB;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs an {@link Idempotent} controller method (#34). In one transaction:
 *
 * <ol>
 *   <li>set {@code lock_timeout} (ADR-0006);
 *   <li>delete the key if it has expired, so it counts as new;
 *   <li>claim the key ({@code INSERT … ON CONFLICT DO NOTHING}). A concurrent duplicate's
 *       uncommitted key makes this wait; once that commits, the claim fails;
 *   <li>claimed: {@code proceed} runs the method (the use case joins this transaction), stores its
 *       response on the key, and the transaction commits;
 *   <li>not claimed: {@code replay}: the same hash replays the stored response, a different one is
 *       a 422.
 * </ol>
 *
 * Only committed outcomes are stored: an exception rolls the key back with everything else, and so
 * does a 5xx response or a transaction marked rollback-only, so the retry runs afresh. Validation
 * of the body happens before the method is called, so its 422 never reaches here.
 *
 * <p>Reading the request is {@link IdempotentRequest}'s job; encoding and decoding stored responses
 * is {@link StoredResponseCodec}'s.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class IdempotencyInterceptor implements MethodInterceptor {

    /** A claim that loses a race with the purge or an expired-key delete is tried once more. */
    private static final int CLAIM_ATTEMPTS = 2;

    private final IdempotencyStore store;

    /** READ COMMITTED: see {@code IdempotencyAutoConfiguration}. */
    private final TransactionTemplate transactionTemplate;

    private final StoredResponseCodec codec;
    private final Clock clock;
    private final Duration keyTtl;
    private final Duration lockTimeout;

    @Override
    public Object invoke(MethodInvocation invocation) throws Throwable {
        IdempotentRequest request = IdempotentRequest.current();
        requireNoActiveTransaction();
        return inOwnTransaction(transaction -> run(invocation, transaction, request));
    }

    /** The key must commit or roll back with the side effect, in a transaction we end. */
    private static void requireNoActiveTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException(
                    "An @Idempotent method must not be called inside a transaction");
        }
    }

    /** Claims the key and runs the method, or replays the response stored on it. */
    private Object run(
            MethodInvocation invocation, TransactionStatus transaction, IdempotentRequest request)
            throws Throwable {
        store.setLockTimeout(lockTimeout);
        // Postgres keeps microseconds.
        OffsetDateTime now = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        for (int attempt = 1; attempt <= CLAIM_ATTEMPTS; attempt++) {
            store.deleteIfExpired(request.customerId(), request.key(), now);
            if (store.claim(request.customerId(), request.key(), request.hash(), now, keyTtl)) {
                return proceed(invocation, transaction, request);
            }
            Optional<StoredKey> stored = store.find(request.customerId(), request.key());
            if (stored.isPresent()) {
                return replay(stored.get(), request);
            }
            // Deleted between the claim and the read (expired meanwhile): claim again.
        }
        throw new IllegalStateException("The idempotency key could not be claimed or read");
    }

    /** Runs the method; stores its response only if it is a committed outcome. */
    private Object proceed(
            MethodInvocation invocation, TransactionStatus transaction, IdempotentRequest request)
            throws Throwable {
        ResponseEntity<?> response = asResponseEntity(invocation.proceed());
        requireNoSwallowedFailure(response, transaction);
        if (!isCommittedOutcome(response, transaction)) {
            // Nothing to replay: the retry runs afresh.
            transaction.setRollbackOnly();
            return response;
        }
        StoredResponse stored = codec.encode(response);
        store.saveResponse(
                request.customerId(),
                request.key(),
                stored.status(),
                stored.body(),
                stored.headers());
        return response;
    }

    private Object replay(StoredKey stored, IdempotentRequest request) {
        if (!MessageDigest.isEqual(stored.requestHash(), request.hash())) {
            throw IdempotencyProblems.reused();
        }
        Short status = stored.status();
        JSONB headers = stored.headers();
        if (status == null || headers == null) {
            // ck_idempotency_key_response and the single transaction make this unreachable.
            throw new IllegalStateException("A committed idempotency key has no response");
        }
        return codec.decode(new StoredResponse(status, stored.body(), headers));
    }

    private static ResponseEntity<?> asResponseEntity(@Nullable Object result) {
        if (!(result instanceof ResponseEntity<?> response)) {
            // The startup check makes this unreachable.
            throw new IllegalStateException("An @Idempotent method must return a ResponseEntity");
        }
        return response;
    }

    /**
     * Something inside failed and was swallowed: the side effect is gone, so a success would be a
     * lie. Throwing stores nothing, and the retry runs afresh.
     */
    private static void requireNoSwallowedFailure(
            ResponseEntity<?> response, TransactionStatus transaction) {
        if (transaction.isRollbackOnly() && !response.getStatusCode().isError()) {
            throw new IllegalStateException(
                    "An @Idempotent method returned "
                            + response.getStatusCode().value()
                            + " but its transaction was rolled back");
        }
    }

    /** A 2xx or 4xx in a transaction that will commit; a 5xx is never one. */
    private static boolean isCommittedOutcome(
            ResponseEntity<?> response, TransactionStatus transaction) {
        return !response.getStatusCode().is5xxServerError() && !transaction.isRollbackOnly();
    }

    /** The work, in a transaction this interceptor owns; checked exceptions pass through as is. */
    private Object inOwnTransaction(TransactionalWork work) throws Throwable {
        try {
            return transactionTemplate.execute(
                    transaction -> {
                        try {
                            return work.run(transaction);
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

    @FunctionalInterface
    private interface TransactionalWork {
        Object run(TransactionStatus transaction) throws Throwable;
    }

    /** Carries a checked exception out of the transaction callback, which rolls back on it. */
    private static final class CheckedFailure extends RuntimeException {
        CheckedFailure(Throwable cause) {
            super(cause);
        }
    }
}
