package io.github.technoflask.flowpay.gateway.limits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.bucket4j.TimeMeter;
import io.github.technoflask.flowpay.gateway.limits.RequestsPerMinute.Limit;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RequestCountsTest {

    private final SetClock clock = new SetClock();
    private final RequestCounts counts =
            new RequestCounts(new RequestsPerMinute(10, 5, 30, 120, 20, 60, 300), clock);

    @Test
    void aBurstUpToTheLimitPassesAndTheNextWaitsForOneToTrickleBack() {
        assertThat(passed(20)).isEqualTo(10);

        // 10 a minute is one every 6 seconds.
        assertThat(counts.count(Limit.TRANSFERS, "a")).isEqualTo(Duration.ofSeconds(6));
        clock.advance(Duration.ofSeconds(6));
        assertThat(passed(5)).isEqualTo(1);
    }

    /** Where a count that resets each minute would allow a second full burst at once. */
    @Test
    void waitingASecondDoesntBringTheWholeLimitBack() {
        passed(10);
        clock.advance(Duration.ofSeconds(1));

        assertThat(passed(10)).isZero();
    }

    @Test
    void anUnusedMinuteFillsItAndNoMoreThanFull() {
        passed(10);
        clock.advance(Duration.ofMinutes(1));
        assertThat(passed(20)).isEqualTo(10);

        clock.advance(Duration.ofDays(1));
        assertThat(passed(20)).isEqualTo(10);
    }

    /** Or being refused, or filling the memory with other callers, would reset a limit. */
    @Test
    void aCountInUseIsNeverForgotten() {
        passed(10);

        for (int second = 0; second < 5; second++) {
            clock.advance(Duration.ofSeconds(1));
            for (int other = 0; other < 10_000; other++) {
                counts.count(Limit.WITHOUT_LOGIN, second + "-" + other);
            }
            assertThat(passed(1)).isZero();
        }
    }

    @Test
    void askingHowLongToWaitCountsNothing() {
        for (int i = 0; i < 100; i++) {
            assertThat(counts.waitFor(Limit.TRANSFERS, "a")).isZero();
        }

        assertThat(passed(20)).isEqualTo(10);
        assertThat(counts.waitFor(Limit.TRANSFERS, "a")).isEqualTo(Duration.ofSeconds(6));
    }

    @Test
    void aMissingLimitStopsTheStartup() {
        assertThatThrownBy(() -> new RequestsPerMinute(10, 0, 30, 120, 20, 60, 300))
                .hasMessageContaining("top-ups");
    }

    private int passed(int attempts) {
        int passed = 0;
        for (int i = 0; i < attempts; i++) {
            if (counts.count(Limit.TRANSFERS, "a").isZero()) {
                passed++;
            }
        }
        return passed;
    }

    private static final class SetClock implements TimeMeter {

        private long nanos;

        void advance(Duration by) {
            nanos += by.toNanos();
        }

        @Override
        public long currentTimeNanos() {
            return nanos;
        }

        @Override
        public boolean isWallClockBased() {
            return false;
        }
    }
}
