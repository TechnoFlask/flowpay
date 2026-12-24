package io.github.technoflask.flowpay.payment.topup.workflow;

import io.temporal.api.common.v1.WorkflowExecution;
import io.temporal.api.enums.v1.EventType;
import io.temporal.api.enums.v1.ResetReapplyExcludeType;
import io.temporal.api.failure.v1.Failure;
import io.temporal.api.history.v1.HistoryEvent;
import io.temporal.api.workflowservice.v1.ResetWorkflowExecutionRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionDescription;
import java.util.List;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Brings a dead workflow back with Temporal's Reset: a new run that replays the old one's history
 * up to a chosen point, without calling anything again, and carries on from there with the code
 * deployed now. Signals that came after that point are given to the new run too.
 *
 * <p>The point depends on how the workflow died:
 *
 * <ul>
 *   <li>failed by a step that broke: just before that step was asked for, so it is asked for again.
 *       Any later, and the new run would find the step's failure in its history and die of it
 *       again. Asking twice is safe: every step is idempotent;
 *   <li>terminated or timed out: its last completed task, since nothing in its history is wrong.
 * </ul>
 */
@Component
@RequiredArgsConstructor
@Slf4j
class DeadWorkflows {

    private final WorkflowClient client;

    /**
     * Resets the latest run of {@code workflowId} if it died. Safe to repeat: a second request for
     * the same dead run is the same reset, by its request id.
     *
     * @return false if it didn't die: it is running or it completed
     * @throws io.temporal.client.WorkflowNotFoundException if Temporal remembers no such workflow
     */
    boolean revive(String workflowId) {
        WorkflowExecutionDescription latest = client.newUntypedWorkflowStub(workflowId).describe();
        if (!isDead(latest)) {
            log.info("Workflow {} is {}; nothing to revive", workflowId, latest.getStatus());
            return false;
        }
        String runId = latest.getExecution().getRunId();
        List<HistoryEvent> history = client.fetchHistory(workflowId, runId).getEvents();
        long resetTo = brokenStep(history).orElseGet(() -> lastCompletedTask(history));
        client.getWorkflowServiceStubs()
                .blockingStub()
                .resetWorkflowExecution(
                        ResetWorkflowExecutionRequest.newBuilder()
                                .setNamespace(client.getOptions().getNamespace())
                                .setWorkflowExecution(
                                        WorkflowExecution.newBuilder()
                                                .setWorkflowId(workflowId)
                                                .setRunId(runId))
                                .setReason("Recovered by an operator")
                                .setRequestId("recover-" + runId)
                                .setWorkflowTaskFinishEventId(resetTo)
                                // An Update's caller is long gone; its answer would go nowhere.
                                .addResetReapplyExcludeTypes(
                                        ResetReapplyExcludeType.RESET_REAPPLY_EXCLUDE_TYPE_UPDATE)
                                .build());
        log.info("Workflow {} ({}) reset to event {}", workflowId, latest.getStatus(), resetTo);
        return true;
    }

    private static boolean isDead(WorkflowExecutionDescription workflow) {
        return switch (workflow.getStatus()) {
            case WORKFLOW_EXECUTION_STATUS_FAILED,
                    WORKFLOW_EXECUTION_STATUS_TERMINATED,
                    WORKFLOW_EXECUTION_STATUS_TIMED_OUT ->
                    true;
            default -> false;
        };
    }

    /**
     * The completed task that asked for the activity the workflow failed on; empty if it didn't
     * fail on one.
     */
    private static OptionalLong brokenStep(List<HistoryEvent> history) {
        HistoryEvent last = history.getLast();
        if (!last.hasWorkflowExecutionFailedEventAttributes()) {
            return OptionalLong.empty();
        }
        Failure failure = last.getWorkflowExecutionFailedEventAttributes().getFailure();
        while (!failure.hasActivityFailureInfo()) {
            if (!failure.hasCause()) {
                return OptionalLong.empty();
            }
            failure = failure.getCause();
        }
        long scheduled = failure.getActivityFailureInfo().getScheduledEventId();
        return history.stream()
                .filter(event -> event.getEventId() == scheduled)
                .filter(HistoryEvent::hasActivityTaskScheduledEventAttributes)
                .mapToLong(
                        event ->
                                event.getActivityTaskScheduledEventAttributes()
                                        .getWorkflowTaskCompletedEventId())
                .findFirst();
    }

    private static long lastCompletedTask(List<HistoryEvent> history) {
        return history.stream()
                .filter(e -> e.getEventType() == EventType.EVENT_TYPE_WORKFLOW_TASK_COMPLETED)
                .mapToLong(HistoryEvent::getEventId)
                .max()
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "The workflow died before its first task completed: there"
                                                + " is nothing to reset to"));
    }
}
