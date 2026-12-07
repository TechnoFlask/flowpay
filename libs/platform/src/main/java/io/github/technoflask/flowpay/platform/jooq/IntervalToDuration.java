package io.github.technoflask.flowpay.platform.jooq;

import java.time.Duration;
import org.jooq.impl.AbstractConverter;
import org.jooq.types.DayToSecond;
import org.jooq.types.YearToMonth;
import org.jooq.types.YearToSecond;
import org.jspecify.annotations.Nullable;

/**
 * A Postgres {@code interval} column as a {@link Duration}. The jOOQ code generator applies it to
 * every {@code interval} column, so a repository reads a window or a timeout as the type the domain
 * uses.
 *
 * <p>An interval with years or months is refused: a month has no fixed length, so no Duration is
 * equal to it. A migration that stores one is a bug, and reading it fails loudly instead of
 * guessing 30 days.
 */
public final class IntervalToDuration extends AbstractConverter<YearToSecond, Duration> {

    public IntervalToDuration() {
        super(YearToSecond.class, Duration.class);
    }

    @Override
    public @Nullable Duration from(@Nullable YearToSecond interval) {
        if (interval == null) {
            return null;
        }
        if (interval.getYears() != 0 || interval.getMonths() != 0) {
            throw new IllegalArgumentException(
                    "An interval with years or months has no fixed length: " + interval);
        }
        return interval.getDayToSecond().toDuration();
    }

    @Override
    public @Nullable YearToSecond to(@Nullable Duration duration) {
        if (duration == null) {
            return null;
        }
        return new YearToSecond(new YearToMonth(), DayToSecond.valueOf(duration));
    }
}
