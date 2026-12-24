package io.github.technoflask.flowpay.reporting.flow.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class SlotTest {

    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);

    @Test
    void anEventFallsInTheQuarterHourItHappenedIn() {
        Slot slot = Slot.of(OffsetDateTime.parse("2026-11-25T18:29:59.999999Z"));

        assertThat(slot.start()).isEqualTo(Instant.parse("2026-11-25T18:15:00Z"));
    }

    @Test
    void aQuarterHourIsItsOwnSlot() {
        Slot slot = Slot.of(OffsetDateTime.parse("2026-11-25T18:30:00Z"));

        assertThat(slot.start()).isEqualTo(Instant.parse("2026-11-25T18:30:00Z"));
    }

    /** Issue #67: 23:59 IST falls in that day's last quarter hour, however late it is consumed. */
    @Test
    void aMinuteBeforeMidnightInIndiaIsInItsLastQuarterHour() {
        Slot slot = Slot.of(OffsetDateTime.of(2026, 11, 25, 23, 59, 30, 0, IST));

        assertThat(slot.start().atOffset(IST).toLocalDateTime()).hasToString("2026-11-25T23:45");
    }

    /**
     * The reason for 15 minutes: a slot never straddles midnight, even in zones on a quarter hour
     * (Nepal, +5:45) or a half hour (India, +5:30).
     */
    @ParameterizedTest
    @ValueSource(strings = {"Asia/Kolkata", "Asia/Kathmandu", "America/St_Johns", "UTC"})
    void aSlotLiesWithinOneDayInAnyZone(String zone) {
        ZoneId id = ZoneId.of(zone);
        OffsetDateTime beforeMidnight =
                LocalDate.of(2026, 11, 25).atTime(23, 59, 59).atZone(id).toOffsetDateTime();
        Instant start = Slot.of(beforeMidnight).start();

        assertThat(LocalDate.ofInstant(start, id)).isEqualTo(LocalDate.of(2026, 11, 25));
        assertThat(LocalDate.ofInstant(start.plusSeconds(Slot.SECONDS - 1), id))
                .isEqualTo(LocalDate.of(2026, 11, 25));
    }

    @Test
    void aStartOffTheQuarterHourIsRefused() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Slot(Instant.parse("2026-11-25T18:16:00Z")));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new Slot(Instant.parse("2026-11-25T18:15:00.001Z")));
    }
}
