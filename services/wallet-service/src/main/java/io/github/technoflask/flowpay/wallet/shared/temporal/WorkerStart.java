package io.github.technoflask.flowpay.wallet.shared.temporal;

import io.github.technoflask.flowpay.platform.Alerts;
import io.github.technoflask.flowpay.platform.schedule.FixedDelaySchedule;
import io.grpc.StatusRuntimeException;
import io.temporal.worker.WorkerFactory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Starts the Temporal worker in the background, trying again until Temporal answers. Temporal's own
 * starter does it once and takes the whole service down if it fails, but only top-ups and disputes
 * need Temporal here: Transfers, balances and Activity don't. It is switched off in {@code
 * application.yml} ({@code spring.temporal.start-workers}).
 *
 * <p>Meanwhile the workflows' calls wait in Temporal. Once started, the worker reconnects by itself
 * and there is nothing left to do here.
 */
@Component
class WorkerStart extends FixedDelaySchedule {

    private static final Duration RETRY = Duration.ofSeconds(10);

    WorkerStart(WorkerFactory workers, Clock clock) {
        super("temporal-worker-start", new Attempt(workers, clock), RETRY, Duration.ZERO);
    }

    /** One try. Alerts on the first failure, then once per {@link #REMINDER} while it goes on. */
    @Slf4j
    @RequiredArgsConstructor
    static final class Attempt implements Runnable {

        static final Duration REMINDER = Duration.ofHours(24);

        private final WorkerFactory workers;
        private final Clock clock;

        private @Nullable Instant alertedAt;

        @Override
        public void run() {
            if (workers.isStarted()) {
                return;
            }
            try {
                workers.start();
                log.info("The Temporal worker has started");
            } catch (StatusRuntimeException e) {
                failed(e);
            }
        }

        private void failed(StatusRuntimeException failure) {
            Instant now = clock.instant();
            if (alertedAt != null && now.isBefore(alertedAt.plus(REMINDER))) {
                return;
            }
            alertedAt = now;
            log.error(
                    Alerts.ALERT,
                    "The Temporal worker can't start: {}. Top-ups and disputes wait; everything"
                            + " else works. Trying again every {} seconds",
                    // The code only: a description can hold a whole stack trace.
                    failure.getStatus().getCode(),
                    RETRY.toSeconds());
        }
    }
}
