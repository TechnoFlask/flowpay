package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.Summary;
import io.temporal.client.WorkflowOptions;
import io.temporal.failure.ApplicationFailure;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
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

    static volatile boolean firstLookFails;

    private TestWorkflowEnvironment temporal;

    @BeforeEach
    void startTemporal() {
        RUNS.clear();
        firstLookFails = false;
        temporal = TestWorkflowEnvironment.newInstance();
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

    /** The failed look has alerted by itself; the night still completes. */
    @Test
    void aFailingLookDoesntStopTheOther() {
        firstLookFails = true;
        LocalDate today = today();

        run();

        assertThat(RUNS).contains(today.minusDays(2) + " SECOND");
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
            if (firstLookFails && look == Look.FIRST) {
                throw ApplicationFailure.newNonRetryableFailure("Stripe is down", "Test");
            }
            return new Summary(List.of(), 0, 0);
        }
    }
}
