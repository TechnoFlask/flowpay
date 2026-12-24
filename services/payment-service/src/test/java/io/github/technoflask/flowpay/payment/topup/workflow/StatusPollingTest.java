package io.github.technoflask.flowpay.payment.topup.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The schedule both waits share (S-20.4, S-21.7): plain arithmetic, so no Temporal needed. */
class StatusPollingTest {

    @Test
    void waitsDoubleFromAMinuteToAnHour() {
        StatusPolling polling = new StatusPolling();
        List<Long> minutes = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            minutes.add(polling.nextWait().toMinutes());
            polling.checked();
        }

        assertThat(minutes).containsExactly(1L, 2L, 4L, 8L, 16L, 32L, 60L, 60L, 60L);
    }

    @Test
    void theAlertIsDueOnTheTenthCheckThenOnceADay() {
        StatusPolling polling = new StatusPolling();
        List<Integer> due = new ArrayList<>();
        for (int check = 1; check <= 60; check++) {
            if (polling.checked()) {
                due.add(check);
            }
        }

        // The checks are an hour apart by then, so 24 of them are a day.
        assertThat(due).containsExactly(10, 34, 58);
        assertThat(polling.checks()).isEqualTo(60);
        assertThat(polling.nextWait()).isEqualTo(Duration.ofHours(1));
    }
}
