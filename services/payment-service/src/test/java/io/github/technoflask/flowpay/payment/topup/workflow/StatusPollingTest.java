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
    void theAlertIsDueOnTheTenthCheckOnly() {
        StatusPolling polling = new StatusPolling();
        List<Integer> due = new ArrayList<>();
        for (int check = 1; check <= 25; check++) {
            if (polling.checked()) {
                due.add(check);
            }
        }

        assertThat(due).containsExactly(StatusPolling.CHECKS_BEFORE_ALERT);
        assertThat(polling.checks()).isEqualTo(25);
        assertThat(polling.nextWait()).isEqualTo(Duration.ofHours(1));
    }
}
