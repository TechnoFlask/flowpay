package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.Summary;
import io.temporal.failure.ChildWorkflowFailure;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Async;
import io.temporal.workflow.ChildWorkflowOptions;
import io.temporal.workflow.Promise;
import io.temporal.workflow.Workflow;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import org.slf4j.Logger;

/**
 * Runs the two looks side by side (S-24.4). "Today" is Temporal's clock in the given zone, so it
 * replays the same. A look that fails has alerted by itself; the other still runs. A day whose
 * workflow is already running (started by hand) is left to that run.
 */
@WorkflowImpl(taskQueues = ReconciliationWorkflow.TASK_QUEUE)
public class NightlyReconciliationWorkflowImpl implements NightlyReconciliationWorkflow {

    private static final Logger log = Workflow.getLogger(NightlyReconciliationWorkflowImpl.class);

    @Override
    public void run(String zone) {
        LocalDate today =
                LocalDate.ofInstant(
                        Instant.ofEpochMilli(Workflow.currentTimeMillis()), ZoneId.of(zone));
        Promise<Summary> first = look(today.minusDays(1), Look.FIRST);
        Promise<Summary> second = look(today.minusDays(2), Look.SECOND);
        awaitQuietly(first);
        awaitQuietly(second);
    }

    private static Promise<Summary> look(LocalDate day, Look look) {
        ReconciliationWorkflow child =
                Workflow.newChildWorkflowStub(
                        ReconciliationWorkflow.class,
                        ChildWorkflowOptions.newBuilder()
                                .setWorkflowId(ReconciliationWorkflow.idFor(day))
                                .setTaskQueue(ReconciliationWorkflow.TASK_QUEUE)
                                .setRetryOptions(ReconciliationWorkflowImpl.RUN_RETRY)
                                .build());
        return Async.function(child::check, day, look);
    }

    private static void awaitQuietly(Promise<Summary> look) {
        try {
            look.get();
        } catch (ChildWorkflowFailure e) {
            log.warn("A reconciliation look didn't finish: {}", e.getMessage());
        }
    }
}
