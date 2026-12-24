package io.github.technoflask.flowpay.platform.jooq;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.jooq.types.YearToSecond;
import org.junit.jupiter.api.Test;

class IntervalToDurationTest {

    private final IntervalToDuration converter = new IntervalToDuration();

    @Test
    void readsDaysAndTimeAsADuration() {
        assertThat(converter.from(YearToSecond.valueOf("+0-0 1 12:30:00.000000")))
                .isEqualTo(Duration.ofHours(36).plusMinutes(30));
    }

    @Test
    void writesADurationBackAsTheSameInterval() {
        Duration window = Duration.ofHours(24);
        assertThat(converter.from(converter.to(window))).isEqualTo(window);
    }

    @Test
    void refusesMonthsAndYears() {
        assertThatThrownBy(() -> converter.from(YearToSecond.valueOf("+0-1 0 00:00:00.000000")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no fixed length");
        assertThatThrownBy(() -> converter.from(YearToSecond.valueOf("+1-0 0 00:00:00.000000")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
