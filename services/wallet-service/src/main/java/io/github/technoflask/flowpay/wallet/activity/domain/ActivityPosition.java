package io.github.technoflask.flowpay.wallet.activity.domain;

import java.time.Instant;
import java.util.Comparator;
import java.util.Objects;
import java.util.UUID;

/**
 * Where an item sits in a Wallet's Activity: newest first by {@code occurredAt}, and by {@code id},
 * also descending, between items of the same instant. Every item's ID is unique across Activity (a
 * Transfer's, a Funding's, a Journal Entry's), so no two items share a position and the order is
 * total: a page boundary can never fall between two items that compare equal. Not every ID is
 * wallet's own UUIDv7 (a Funding's is payment-service's top-up id); the order needs them unique,
 * not time-ordered. How a position travels as a cursor is the API's business.
 */
public record ActivityPosition(Instant occurredAt, UUID id) {

    /**
     * UUIDs as Postgres orders them: as unsigned bytes. {@link UUID#compareTo} compares signed
     * halves, which disagrees for any UUID with a half's top bit set, so the merge in memory would
     * not match the order each source's {@code ORDER BY id} returned.
     */
    public static final Comparator<UUID> UUID_ORDER =
            Comparator.comparing(UUID::getMostSignificantBits, Long::compareUnsigned)
                    .thenComparing(UUID::getLeastSignificantBits, Long::compareUnsigned);

    /** Newest first: the first item of a page sorts before every later one. */
    public static final Comparator<ActivityPosition> NEWEST_FIRST =
            Comparator.comparing(ActivityPosition::occurredAt)
                    .thenComparing(ActivityPosition::id, UUID_ORDER)
                    .reversed();

    public ActivityPosition {
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(id, "id");
    }
}
