package io.github.technoflask.flowpay.platform.idempotency;

import static io.github.technoflask.flowpay.platform.idempotency.IdempotencyKeyTable.CREATED_AT;
import static io.github.technoflask.flowpay.platform.idempotency.IdempotencyKeyTable.CUSTOMER_ID;
import static io.github.technoflask.flowpay.platform.idempotency.IdempotencyKeyTable.EXPIRES_AT;
import static io.github.technoflask.flowpay.platform.idempotency.IdempotencyKeyTable.IDEMPOTENCY_KEY;
import static io.github.technoflask.flowpay.platform.idempotency.IdempotencyKeyTable.KEY;
import static io.github.technoflask.flowpay.platform.idempotency.IdempotencyKeyTable.REQUEST_HASH;
import static io.github.technoflask.flowpay.platform.idempotency.IdempotencyKeyTable.RESPONSE_BODY;
import static io.github.technoflask.flowpay.platform.idempotency.IdempotencyKeyTable.RESPONSE_HEADERS;
import static io.github.technoflask.flowpay.platform.idempotency.IdempotencyKeyTable.RESPONSE_STATUS;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.JSONB;
import org.jspecify.annotations.Nullable;

/** The {@code idempotency_key} rows. Every method runs in the caller's transaction. */
@RequiredArgsConstructor
final class IdempotencyStore {

    private final DSLContext dsl;

    /**
     * A key as read: its request's hash and the response to replay. The response columns are
     * nullable in the table, so they are here too; a committed key always has a status and headers.
     *
     * @param body null for a response without one
     */
    record StoredKey(
            byte[] requestHash,
            @Nullable Short status,
            @Nullable JSONB body,
            @Nullable JSONB headers) {}

    /**
     * Caps every lock wait in the rest of the transaction (ADR-0006): the wait on a concurrent
     * duplicate's key here, and the use case's account locks after it.
     */
    void setLockTimeout(Duration timeout) {
        // A long, never user input; SET takes no bind parameters.
        dsl.execute("SET LOCAL lock_timeout = '" + timeout.toMillis() + "ms'");
    }

    /**
     * Deletes the key if it has expired but the purge has not got to it yet, so it counts as new.
     * Waits on the row if a concurrent request is deleting it too.
     */
    void deleteIfExpired(UUID customerId, String key, OffsetDateTime now) {
        dsl.deleteFrom(IDEMPOTENCY_KEY)
                .where(CUSTOMER_ID.eq(customerId))
                .and(KEY.eq(key))
                .and(EXPIRES_AT.le(now))
                .execute();
    }

    /**
     * Claims the key: the transaction's first write. If a concurrent transaction holds the same
     * uncommitted key, this waits until it commits (then returns false) or rolls back (then
     * inserts).
     *
     * @return false if the key already exists
     */
    boolean claim(
            UUID customerId, String key, byte[] requestHash, OffsetDateTime now, Duration ttl) {
        return dsl.insertInto(IDEMPOTENCY_KEY)
                        .set(CUSTOMER_ID, customerId)
                        .set(KEY, key)
                        .set(REQUEST_HASH, requestHash)
                        .set(CREATED_AT, now)
                        .set(EXPIRES_AT, now.plus(ttl))
                        // Named, so no other constraint's violation is swallowed.
                        .onConflict(CUSTOMER_ID, KEY)
                        .doNothing()
                        .execute()
                == 1;
    }

    Optional<StoredKey> find(UUID customerId, String key) {
        return dsl.select(REQUEST_HASH, RESPONSE_STATUS, RESPONSE_BODY, RESPONSE_HEADERS)
                .from(IDEMPOTENCY_KEY)
                .where(CUSTOMER_ID.eq(customerId))
                .and(KEY.eq(key))
                .fetchOptional(
                        row ->
                                new StoredKey(
                                        row.get(REQUEST_HASH),
                                        row.get(RESPONSE_STATUS),
                                        row.get(RESPONSE_BODY),
                                        row.get(RESPONSE_HEADERS)));
    }

    /** Stores the response on the key this transaction claimed. */
    void saveResponse(
            UUID customerId, String key, short status, @Nullable JSONB body, JSONB headers) {
        int updated =
                dsl.update(IDEMPOTENCY_KEY)
                        .set(RESPONSE_STATUS, status)
                        .set(RESPONSE_BODY, body)
                        .set(RESPONSE_HEADERS, headers)
                        .where(CUSTOMER_ID.eq(customerId))
                        .and(KEY.eq(key))
                        .execute();
        if (updated != 1) {
            throw new IllegalStateException("The claimed idempotency key row is missing");
        }
    }
}
