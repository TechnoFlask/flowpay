package io.github.technoflask.flowpay.kyc.application.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class CooldownScheduleTest {

    private final CooldownSchedule schedule =
            new CooldownSchedule(
                    List.of(
                            Duration.ofHours(1),
                            Duration.ofHours(24),
                            Duration.ofHours(72),
                            Duration.ofDays(7)));

    @Test
    void growsWithEachRejection() {
        assertThat(schedule.after(1)).isEqualTo(Duration.ofHours(1));
        assertThat(schedule.after(2)).isEqualTo(Duration.ofHours(24));
        assertThat(schedule.after(3)).isEqualTo(Duration.ofHours(72));
        assertThat(schedule.after(4)).isEqualTo(Duration.ofDays(7));
    }

    /** A cap set above the schedule's length keeps the longest step. */
    @Test
    void staysAtTheLastStep() {
        assertThat(schedule.after(9)).isEqualTo(Duration.ofDays(7));
    }

    @Test
    void needsARejection() {
        assertThatThrownBy(() -> schedule.after(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAnEmptyOrNonPositiveSchedule() {
        assertThatThrownBy(() -> new CooldownSchedule(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CooldownSchedule(List.of(Duration.ZERO)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CooldownSchedule(List.of(Duration.ofHours(-1))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAShrinkingSchedule() {
        assertThatThrownBy(
                        () ->
                                new CooldownSchedule(
                                        List.of(Duration.ofHours(24), Duration.ofHours(1))))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
