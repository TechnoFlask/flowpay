package io.github.technoflask.flowpay.platform.time;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

/**
 * Instants as Postgres stores them: {@code timestamptz} keeps microseconds, so an instant with
 * nanoseconds would come back different from what was saved. Take "now" through {@link #now} and a
 * domain object equals the row it was saved as.
 */
public final class Timestamps {

    private Timestamps() {}

    /** The clock's instant, truncated to the microsecond. */
    public static Instant now(Clock clock) {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    /**
     * The instant itself, checked to fit a {@code timestamptz} column: for jOOQ columns generated
     * as {@code Instant}.
     *
     * @throws IllegalArgumentException if it has sub-microsecond digits: Postgres would silently
     *     round them, so the row would differ from the domain object. The caller forgot {@link
     *     #now}
     */
    public static Instant stored(Instant instant) {
        if (!instant.truncatedTo(ChronoUnit.MICROS).equals(instant)) {
            throw new IllegalArgumentException(
                    "Timestamps are stored to the microsecond; truncate before saving");
        }
        return instant;
    }

    /**
     * The instant as a {@code timestamptz} column value, in UTC.
     *
     * @throws IllegalArgumentException if it has sub-microsecond digits: Postgres would silently
     *     round them, so the caller forgot {@link #now}
     */
    public static OffsetDateTime toColumn(Instant instant) {
        return stored(instant).atOffset(ZoneOffset.UTC);
    }
}
