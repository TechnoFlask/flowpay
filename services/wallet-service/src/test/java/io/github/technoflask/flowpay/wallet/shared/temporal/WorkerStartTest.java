package io.github.technoflask.flowpay.wallet.shared.temporal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.grpc.Status;
import io.temporal.worker.WorkerFactory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** Each try at starting the worker, against a Temporal that is down and then comes back. */
@ExtendWith(OutputCaptureExtension.class)
class WorkerStartTest {

    private static final String ALERT = "The Temporal worker can't start";

    private final WorkerFactory workers = mock(WorkerFactory.class);
    private final Clock clock = mock(Clock.class);
    private final WorkerStart.Attempt attempt = new WorkerStart.Attempt(workers, clock);

    @Test
    void itTriesUntilTemporalAnswersThenStops() {
        when(clock.instant()).thenReturn(Instant.EPOCH);
        doThrow(Status.UNAVAILABLE.asRuntimeException()).doNothing().when(workers).start();

        attempt.run();
        attempt.run();
        when(workers.isStarted()).thenReturn(true);
        attempt.run();

        verify(workers, times(2)).start();
    }

    @Test
    void anOutageAlertsAtOnceThenOnceADay(CapturedOutput output) {
        doThrow(Status.UNAVAILABLE.asRuntimeException()).when(workers).start();

        attemptAt(Duration.ZERO);
        attemptAt(Duration.ofHours(23));
        assertThat(output).containsOnlyOnce(ALERT);

        attemptAt(Duration.ofHours(24));
        assertThat(output.getOut().split(ALERT, -1)).hasSize(3);
    }

    private void attemptAt(Duration sinceTheFirst) {
        when(clock.instant()).thenReturn(Instant.EPOCH.plus(sinceTheFirst));
        attempt.run();
    }
}
