package io.github.technoflask.flowpay.reporting.summary.domain;

import io.github.technoflask.flowpay.reporting.shared.Days;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * The India days a summary covers: today and the {@code days - 1} before it, so one day is today
 * only. Today is still going, so its totals are partial; the others are closed.
 *
 * @param today the India day it is now
 * @param days how many days, today included
 */
public record SummaryRange(LocalDate today, int days) {

    public static final int MAX_DAYS = 31;

    public SummaryRange {
        Objects.requireNonNull(today, "today");
        if (days < 1 || days > MAX_DAYS) {
            throw new IllegalArgumentException("A summary covers 1 to " + MAX_DAYS + " days");
        }
    }

    /** The range ending on the India day {@code now} falls on. */
    public static SummaryRange endingAt(Instant now, int days) {
        return new SummaryRange(LocalDate.ofInstant(now, Days.ZONE), days);
    }

    /** Only today is partial: its totals still grow, while every earlier day is closed. */
    public boolean isPartial(LocalDate day) {
        return day.equals(today);
    }

    /** The first day of the month it is now, however many days the range covers. */
    public LocalDate monthStart() {
        return today.withDayOfMonth(1);
    }

    public LocalDate first() {
        return today.minusDays(days - 1L);
    }

    /** Oldest first. */
    public List<LocalDate> dates() {
        return first().datesUntil(today.plusDays(1)).toList();
    }

    /** The first day's start, India time. */
    public Instant from() {
        return first().atStartOfDay(Days.ZONE).toInstant();
    }

    /**
     * Tomorrow's start, India time: an event dated past now, from a clock ahead of ours, is not on
     * any day of the range.
     */
    public Instant until() {
        return today.plusDays(1).atStartOfDay(Days.ZONE).toInstant();
    }
}
