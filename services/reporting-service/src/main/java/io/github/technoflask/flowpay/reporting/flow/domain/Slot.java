package io.github.technoflask.flowpay.reporting.flow.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;

/**
 * The 15-minute bucket, in UTC, that a fact's event fell in: all of its time a fact keeps. Every
 * time zone's offset is a whole number of 15 minutes, so a slot lies wholly inside one calendar day
 * in any zone, and a fact can be put on its day in any zone later without keeping the exact time.
 *
 * @param start the bucket's first instant, on a quarter hour of UTC
 */
public record Slot(Instant start) {

    /** Reporting's days are India's (ADR-0014). */
    public static final ZoneId DAY_ZONE = ZoneId.of("Asia/Kolkata");

    static final long SECONDS = 15 * 60;

    public Slot {
        Objects.requireNonNull(start, "start");
        if (start.getNano() != 0 || start.getEpochSecond() % SECONDS != 0) {
            throw new IllegalArgumentException(start + " is not on a quarter hour");
        }
    }

    /** The slot the event's own time ({@code ce_time}) falls in, not the time it was consumed. */
    public static Slot of(OffsetDateTime occurredAt) {
        long seconds = occurredAt.toInstant().getEpochSecond();
        return new Slot(Instant.ofEpochSecond(Math.floorDiv(seconds, SECONDS) * SECONDS));
    }

    /** The India calendar day the slot is on. */
    public LocalDate day() {
        return LocalDate.ofInstant(start, DAY_ZONE);
    }
}
