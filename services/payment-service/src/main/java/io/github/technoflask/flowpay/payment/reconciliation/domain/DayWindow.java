package io.github.technoflask.flowpay.payment.reconciliation.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

/**
 * A calendar day in the configured zone as the instants the comparison uses (S-24.8): local
 * midnight to the next local midnight, {@code [from, to)}. Timestamps stay UTC everywhere else.
 */
public record DayWindow(LocalDate day, Instant from, Instant to) {

    public DayWindow {
        Objects.requireNonNull(day, "day");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
    }

    public static DayWindow of(LocalDate day, ZoneId zone) {
        return new DayWindow(
                day,
                day.atStartOfDay(zone).toInstant(),
                day.plusDays(1).atStartOfDay(zone).toInstant());
    }
}
