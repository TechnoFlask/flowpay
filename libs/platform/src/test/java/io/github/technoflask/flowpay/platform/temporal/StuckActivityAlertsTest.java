package io.github.technoflask.flowpay.platform.temporal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityOptions;
import io.temporal.client.WorkflowFailedException;
import io.temporal.client.WorkflowOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ApplicationFailure;
import io.temporal.testing.TestEnvironmentOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import io.temporal.worker.WorkerFactoryOptions;
import io.temporal.workflow.Workflow;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * On Temporal's in-process test server, whose skipped clock both the retries and the alerts read: a
 * step fails for a scripted time, and the log shows who was told.
 */
@ExtendWith(OutputCaptureExtension.class)
@Timeout(60)
class StuckActivityAlertsTest {

    private static final String QUEUE = "test";
    private static final String ALERT = "is still retried";

    private TestWorkflowEnvironment temporal;
    private FailingStep step;

    @BeforeEach
    void startTemporal() {
        // The environment's clock is only known once it exists, after its interceptors.
        AtomicReference<LongSupplier> now = new AtomicReference<>(System::currentTimeMillis);
        temporal =
                TestWorkflowEnvironment.newInstance(
                        TestEnvironmentOptions.newBuilder()
                                .setWorkerFactoryOptions(
                                        WorkerFactoryOptions.newBuilder()
                                                .setWorkerInterceptors(
                                                        new StuckActivityAlerts(
                                                                new ServerClock(now)))
                                                .build())
                                .build());
        now.set(temporal::currentTimeMillis);
        step = new FailingStep(temporal::currentTimeMillis);
        Worker worker = temporal.newWorker(QUEUE);
        worker.registerWorkflowImplementationTypes(OneStepImpl.class);
        worker.registerActivitiesImplementations(step);
        temporal.start();
    }

    @AfterEach
    void stopTemporal() {
        temporal.close();
    }

    /** An outage that passes in time stays silent. */
    @Test
    void aFailureThatPassesWithinFifteenMinutesTellsNobody(CapturedOutput output) {
        step.failsFor = Duration.ofMinutes(10);

        run(null);

        assertThat(output.getAll()).doesNotContain(ALERT);
    }

    /** One alert for all the retries of a day, and a word when it passes. */
    @Test
    void aFailureThatLastsAlertsOnce(CapturedOutput output) {
        step.failsFor = Duration.ofHours(20);

        run(null);

        assertThat(output.getAll())
                .containsOnlyOnce(ALERT)
                .contains("OneStep only-one: its step Try has failed for ")
                .contains("the database is down")
                .contains("its step Try passed on attempt ");
    }

    @Test
    void aFailureThatGoesOnForDaysAlertsOnceADay(CapturedOutput output) {
        step.failsFor = Duration.ofHours(60);

        run(null);

        // A quarter of an hour in, then after one day and after two.
        assertThat(output.getAll().split(ALERT, -1)).hasSize(4);
    }

    /** Its workflow is told at once and decides, so this stays quiet. */
    @Test
    void aNonRetryableFailureIsTheWorkflowsToHandle(CapturedOutput output) {
        // The retries are five minutes apart by then, so the refusal is the first past fifteen.
        step.failsFor = Duration.ofMinutes(14);
        step.thenRefuses = true;
        long started = temporal.currentTimeMillis();

        assertThatThrownBy(() -> run(null)).isInstanceOf(WorkflowFailedException.class);

        assertThat(Duration.ofMillis(temporal.currentTimeMillis() - started))
                .isGreaterThan(StuckActivityAlerts.STUCK_AFTER);
        assertThat(output.getAll()).doesNotContain(ALERT);
    }

    /** It gives up by itself, and its workflow says so. */
    @Test
    void aStepWithATimeLimitIsLeftOut(CapturedOutput output) {
        step.failsFor = Duration.ofDays(1);

        assertThatThrownBy(() -> run(Duration.ofHours(2)))
                .isInstanceOf(WorkflowFailedException.class);

        assertThat(output.getAll()).doesNotContain(ALERT);
    }

    private void run(@Nullable Duration givesUpAfter) {
        temporal.getWorkflowClient()
                .newWorkflowStub(
                        OneStep.class,
                        WorkflowOptions.newBuilder()
                                .setWorkflowId("only-one")
                                .setTaskQueue(QUEUE)
                                .build())
                .run(givesUpAfter);
    }

    @WorkflowInterface
    public interface OneStep {

        @WorkflowMethod
        void run(@Nullable Duration givesUpAfter);
    }

    /** Retries like the money workflows' steps: at most five minutes apart, with no limit. */
    public static class OneStepImpl implements OneStep {

        @Override
        public void run(@Nullable Duration givesUpAfter) {
            ActivityOptions.Builder options =
                    ActivityOptions.newBuilder()
                            .setStartToCloseTimeout(Duration.ofSeconds(10))
                            .setRetryOptions(
                                    RetryOptions.newBuilder()
                                            .setMaximumInterval(Duration.ofMinutes(5))
                                            .build());
            if (givesUpAfter != null) {
                options.setScheduleToCloseTimeout(givesUpAfter);
            }
            Workflow.newActivityStub(Step.class, options.build()).attempt();
        }
    }

    @ActivityInterface
    public interface Step {

        @io.temporal.activity.ActivityMethod(name = "Try")
        void attempt();
    }

    /** Fails until {@link #failsFor} has passed since its first attempt. */
    static class FailingStep implements Step {

        private final LongSupplier clock;
        private long firstAttempt;
        volatile Duration failsFor = Duration.ZERO;
        volatile boolean thenRefuses;

        FailingStep(LongSupplier clock) {
            this.clock = clock;
        }

        @Override
        public synchronized void attempt() {
            long now = clock.getAsLong();
            if (firstAttempt == 0) {
                firstAttempt = now;
            }
            if (now - firstAttempt < failsFor.toMillis()) {
                throw new IllegalStateException("the database is down");
            }
            if (thenRefuses) {
                throw ApplicationFailure.newNonRetryableFailure("refused for good", "Refused");
            }
        }
    }

    /** The test server's clock, which skips ahead while a test waits. */
    private static final class ServerClock extends Clock {

        private final AtomicReference<LongSupplier> now;

        ServerClock(AtomicReference<LongSupplier> now) {
            this.now = now;
        }

        @Override
        public Instant instant() {
            return Instant.ofEpochMilli(now.get().getAsLong());
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}
