package io.github.technoflask.flowpay.wallet.activity.domain;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.Comparator;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Where an item sits in a Wallet's Activity: newest first by {@code occurredAt}, and by {@code id},
 * also descending, between items of the same instant. IDs are unique across every source, so no two
 * items share a position and the order is total: a page boundary can never fall between two items
 * that compare equal.
 *
 * <p>As a cursor it is opaque to the client: a base64url token, so the app passes it back and never
 * builds or reads one.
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

    private static final String SEPARATOR = "|";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    public ActivityPosition {
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(id, "id");
    }

    /** The opaque token a page hands out as its {@code nextCursor}. */
    public String toCursor() {
        return ENCODER.encodeToString(
                (occurredAt + SEPARATOR + id).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * The position a token from {@link #toCursor} names; empty for anything else. Only the exact
     * form this class writes is accepted (canonical instant and UUID, whole microseconds, as
     * Postgres stores them), so a cursor means one thing.
     */
    public static Optional<ActivityPosition> fromCursor(String cursor) {
        try {
            String decoded = new String(DECODER.decode(cursor), StandardCharsets.UTF_8);
            int at = decoded.indexOf(SEPARATOR);
            if (at < 0) {
                return Optional.empty();
            }
            String instantText = decoded.substring(0, at);
            String idText = decoded.substring(at + 1);
            Instant occurredAt = Instant.parse(instantText);
            UUID id = UUID.fromString(idText);
            boolean canonical =
                    occurredAt.toString().equals(instantText) && id.toString().equals(idText);
            boolean wholeMicros = occurredAt.getNano() % 1_000 == 0;
            return canonical && wholeMicros
                    ? Optional.of(new ActivityPosition(occurredAt, id))
                    : Optional.empty();
        } catch (IllegalArgumentException | DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
