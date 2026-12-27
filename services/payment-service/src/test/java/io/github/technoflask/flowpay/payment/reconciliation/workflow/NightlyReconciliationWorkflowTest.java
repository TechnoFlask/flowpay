package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.Summary;
import io.temporal.client.WorkflowOptions;
import io.temporal.failure.ApplicationFailure;
import io.temporal.testing.TestEnvironmentOptions;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * The nightly workflow (S-24.4): yesterday's first look and the day before's second, in the given
 * zone, each its own child; one failing doesn't stop the other.
 */
@Timeout(60)
class NightlyReconciliationWorkflowTest {

    private static final String INDIA = "Asia/Kolkata";

    /** Each child run, as {@code "<day> <look>"}. */
    static final List<String> RUNS = new CopyOnWriteArrayList<>();

    /** How many more attempts at the first look fail. */
    static final AtomicInteger firstLookFailures = new AtomicInteger();

    private TestWorkflowEnvironment temporal;

    @BeforeEach
    void startTemporal() {
        RUNS.clear();
        firstLookFailures.set(0);
        // Noon in India, so midnight can't pass between working out today and the run doing so.
        temporal =
                TestWorkflowEnvironment.newInstance(
                        TestEnvironmentOptions.newBuilder()
                                .setInitialTime(Instant.parse("2026-12-20T06:30:00Z"))
                                .build());
        Worker worker = temporal.newWorker(ReconciliationWorkflow.TASK_QUEUE);
        worker.registerWorkflowImplementationTypes(
                NightlyReconciliationWorkflowImpl.class, FakeDay.class);
        temporal.start();
    }

    @AfterEach
    void stopTemporal() {
        temporal.close();
    }

    @Test
    void checksYesterdayFirstAndTheDayBeforeSecond() {
        LocalDate today = today();

        run();

        assertThat(RUNS)
                .containsExactlyInAnyOrder(
                        today.minusDays(1) + " FIRST", today.minusDays(2) + " SECOND");
    }

    /** The failed look has alerted by itself; the night still completes, after four attempts. */
    @Test
    void aFailingLookDoesntStopTheOther() {
        firstLookFailures.set(100);
        LocalDate today = today();

        run();

        assertThat(RUNS).containsOnlyOnce(today.minusDays(2) + " SECOND");
        assertThat(RUNS.stream().filter((today.minusDays(1) + " FIRST")::equals)).hasSize(4);
    }

    /** Down for an hour and a half: the third attempt passes, and there is no fourth. */
    @Test
    void aFailedLookRunsAgainUntilItPasses() {
        firstLookFailures.set(2);
        LocalDate today = today();
        long started = temporal.currentTimeMillis();

        run();

        assertThat(RUNS.stream().filter((today.minusDays(1) + " FIRST")::equals)).hasSize(3);
        assertThat(Duration.ofMillis(temporal.currentTimeMillis() - started))
                .isGreaterThanOrEqualTo(Duration.ofMinutes(90));
    }

    private void run() {
        temporal.getWorkflowClient()
                .newWorkflowStub(
                        NightlyReconciliationWorkflow.class,
                        WorkflowOptions.newBuilder()
                                .setWorkflowId(NightlyReconciliationWorkflow.SCHEDULE_ID)
                                .setTaskQueue(ReconciliationWorkflow.TASK_QUEUE)
                                .build())
                .run(INDIA);
    }

    private LocalDate today() {
        return LocalDate.ofInstant(
                Instant.ofEpochMilli(temporal.currentTimeMillis()), ZoneId.of(INDIA));
    }

    /** A day's run that only records it was asked. */
    public static class FakeDay implements ReconciliationWorkflow {

        @Override
        public Summary check(LocalDate day, Look look) {
            RUNS.add(day + " " + look);
            if (look == Look.FIRST && firstLookFailures.getAndDecrement() > 0) {
                throw ApplicationFailure.newFailure("Stripe is down", "Test");
            }
            return new Summary(List.of(), 0, 0);
        }
    }
}
