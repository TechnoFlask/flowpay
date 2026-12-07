package io.github.technoflask.flowpay.wallet.activity.api;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * An {@link ActivityPosition} as the API's opaque cursor: base64url of {@code instant|uuid}. The
 * app passes it back and never builds or reads one.
 *
 * <p>Only a token this class wrote is accepted: decoding, then encoding again must give back the
 * same string. That rejects every other spelling of a position (padding, stray trailing bits,
 * upper-case UUIDs, extra digits), so a cursor means one thing.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ActivityCursor {

    /**
     * Instants a stored movement can have. Anything outside is refused here, not sent to Postgres,
     * whose {@code timestamptz} can't hold most of what {@link Instant#parse} reads (a 500).
     */
    private static final Instant EARLIEST = Instant.EPOCH;

    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59.999999Z");

    private static final String SEPARATOR = "|";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    public static String encode(ActivityPosition position) {
        String plain = position.occurredAt() + SEPARATOR + position.id();
        return ENCODER.encodeToString(plain.getBytes(StandardCharsets.UTF_8));
    }

    /** The position {@code cursor} names; empty for anything {@link #encode} did not write. */
    public static Optional<ActivityPosition> decode(String cursor) {
        try {
            String plain = new String(DECODER.decode(cursor), StandardCharsets.UTF_8);
            int at = plain.indexOf(SEPARATOR);
            if (at < 0) {
                return Optional.empty();
            }
            ActivityPosition position =
                    new ActivityPosition(
                            Instant.parse(plain.substring(0, at)),
                            UUID.fromString(plain.substring(at + 1)));
            return storable(position.occurredAt()) && encode(position).equals(cursor)
                    ? Optional.of(position)
                    : Optional.empty();
        } catch (IllegalArgumentException | DateTimeParseException _) {
            return Optional.empty();
        }
    }

    /**
     * The position a validated {@code cursor} names, or null for none (the first page).
     *
     * @throws IllegalArgumentException if it is not valid; {@code ValidCursor} refuses those first
     */
    public static @Nullable ActivityPosition positionOf(@Nullable String cursor) {
        if (cursor == null) {
            return null;
        }
        return decode(cursor)
                .orElseThrow(() -> new IllegalArgumentException("cursor was not validated"));
    }

    /**
     * Within range, and in whole microseconds as Postgres stores them: a finer instant would be
     * rounded in the paging query and could skip or repeat an item.
     */
    private static boolean storable(Instant instant) {
        return !instant.isBefore(EARLIEST)
                && !instant.isAfter(LATEST)
                && instant.getNano() % 1_000 == 0;
    }
}
