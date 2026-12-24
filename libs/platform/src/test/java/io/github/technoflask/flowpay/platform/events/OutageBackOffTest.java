package io.github.technoflask.flowpay.platform.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.jooq.tools.jdbc.MockConnection;
import org.jooq.tools.jdbc.MockResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.util.backoff.BackOffExecution;
import org.springframework.util.backoff.FixedBackOff;

/** What a failed event waits for, and who hears of an outage, against a scripted database. */
@ExtendWith(OutputCaptureExtension.class)
class OutageBackOffTest {

    private static final String ALERT = "The database has not answered since";
    private static final String LEAKED_VALUE = "ABCDE1234F";

    private boolean down;
    private Instant now = Instant.parse("2026-12-24T14:00:00Z");

    private final DatabaseOutage outage =
            new DatabaseOutage(
                    DSL.using(
                            new MockConnection(
                                    context -> {
                                        if (down) {
                                            throw new SQLException(LEAKED_VALUE, "08006");
                                        }
                                        return new MockResult[] {new MockResult(1)};
                                    }),
                            SQLDialect.POSTGRES),
                    new TestClock());

    /** Two retries of 1 ms, so three attempts in all. */
    private final BackOffExecution backOff =
            new OutageBackOff(outage, Duration.ofSeconds(10), new FixedBackOff(1, 2)).start();

    @Test
    void failuresWithAHealthyDatabaseRunOut() {
        assertThat(backOff.nextBackOff()).isEqualTo(1);
        assertThat(backOff.nextBackOff()).isEqualTo(1);
        assertThat(backOff.nextBackOff()).isEqualTo(BackOffExecution.STOP);
    }

    /** The attempts used before the outage still count after it. */
    @Test
    void failuresDuringAnOutageDoNotCount() {
        assertThat(backOff.nextBackOff()).isEqualTo(1);

        down = true;
        for (int i = 0; i < 100; i++) {
            assertThat(backOff.nextBackOff()).isEqualTo(10_000);
        }

        down = false;
        assertThat(backOff.nextBackOff()).isEqualTo(1);
        assertThat(backOff.nextBackOff()).isEqualTo(BackOffExecution.STOP);
    }

    @Test
    void anOutageAlertsAtOnceThenOnceADay(CapturedOutput output) {
        down = true;
        outage.isOngoing();
        outage.isOngoing();
        now = now.plus(Duration.ofHours(23));
        outage.isOngoing();
        assertThat(output.getAll()).containsOnlyOnce(ALERT).doesNotContain(LEAKED_VALUE);

        now = now.plus(Duration.ofHours(1));
        outage.isOngoing();
        // Still the same outage: the reminder says when it began.
        assertThat(output.getAll().lines().filter(line -> line.contains(ALERT)))
                .hasSize(2)
                .allMatch(line -> line.contains("2026-12-24T14:00:00Z"));
    }

    @Test
    void anOutageThatIsOverSaysSoAndTheNextOneAlertsAgain(CapturedOutput output) {
        down = true;
        outage.isOngoing();
        now = now.plus(Duration.ofMinutes(10));
        outage.answered();
        outage.answered();
        assertThat(output.getAll()).containsOnlyOnce("answers again, after PT10M");

        outage.isOngoing();
        assertThat(output.getAll().lines().filter(line -> line.contains(ALERT))).hasSize(2);
    }

    private final class TestClock extends Clock {

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            throw new UnsupportedOperationException();
        }
    }
}
