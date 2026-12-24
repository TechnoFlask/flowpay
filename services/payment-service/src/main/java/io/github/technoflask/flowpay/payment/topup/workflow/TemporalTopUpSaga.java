package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.Input;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentCanceled;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.PaymentSucceeded;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.RefundCanceled;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.RefundFailed;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.RefundSucceeded;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow.StartOutcome;
import io.grpc.Context;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.temporal.api.enums.v1.WorkflowIdConflictPolicy;
import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.UpdateOptions;
import io.temporal.client.WithStartWorkflowOperation;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowException;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowServiceException;
import io.temporal.client.WorkflowUpdateException;
import io.temporal.client.WorkflowUpdateHandle;
import io.temporal.client.WorkflowUpdateStage;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * {@link TopUpSaga} on Temporal (S-19.1). {@link #startOrAttach} is one Update-With-Start call:
 * start the workflow unless one with this id is running ({@code USE_EXISTING}), and in the same
 * call send it the {@code AwaitStart} Update, whose answer we wait for, bounded.
 *
 * <ul>
 *   <li>The Update has a fixed id per Top-up, so a repeated request joins the first one's Update
 *       instead of adding another.
 *   <li>A closed workflow is never started again ({@code REJECT_DUPLICATE}): its id is answered
 *       from the row. Past Temporal's retention that guard is gone, which is why {@link
 *       io.github.technoflask.flowpay.payment.topup.usecase.StartTopUp} answers a final Top-up
 *       without calling here (S-19.2).
 * </ul>
 */
@Component
@RequiredArgsConstructor
@Slf4j
class TemporalTopUpSaga implements TopUpSaga {

    /** One AwaitStart Update per Top-up: repeats join it. */
    private static final String START_UPDATE_ID = "await-start";

    /** Fires the deadlines of the starts; a daemon, so it never holds up a shutdown. */
    private static final ScheduledExecutorService DEADLINES =
            Executors.newSingleThreadScheduledExecutor(
                    Thread.ofPlatform().daemon().name("top-up-start-deadlines").factory());

    private final WorkflowClient client;
    private final PaymentWindow paymentWindow;
    private final DeadWorkflows deadWorkflows;

    @Override
    public StartAnswer startOrAttach(TopUp topUp, Duration wait) {
        TopUpWorkflow workflow =
                client.newWorkflowStub(
                        TopUpWorkflow.class,
                        WorkflowOptions.newBuilder()
                                .setWorkflowId(topUp.id().toString())
                                .setTaskQueue(TopUpWorkflow.TASK_QUEUE)
                                .setWorkflowIdConflictPolicy(
                                        WorkflowIdConflictPolicy
                                                .WORKFLOW_ID_CONFLICT_POLICY_USE_EXISTING)
                                .setWorkflowIdReusePolicy(
                                        WorkflowIdReusePolicy
                                                .WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                                .build());
        Input input =
                new Input(
                        topUp.id(),
                        topUp.customerId(),
                        topUp.amount().toPlainString(),
                        topUp.amount().currency().name(),
                        paymentWindow.value());
        // One wait for both: what the start leaves of it is the answer's.
        long deadline = System.nanoTime() + wait.toNanos();
        Optional<WorkflowUpdateHandle<StartOutcome>> update = start(workflow, input, wait);
        if (update.isEmpty()) {
            log.info("Top-up {}'s workflow is closed; answering from its row", topUp.id());
            return new StillWorking();
        }
        long left = Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime()));
        try {
            return answer(update.get().getResultAsync(left, TimeUnit.MILLISECONDS).get());
        } catch (ExecutionException e) {
            // Timed out, or Temporal went away after the start: the workflow has started, so it
            // carries on either way.
            if (e.getCause() instanceof WorkflowServiceException) {
                return new StillWorking();
            }
            throw new IllegalStateException("Top-up " + topUp.id() + " could not start", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new StillWorking();
        }
    }

    /**
     * Sends the start and its Update. Returns once the worker has accepted the Update:
     * payment-service's own worker, in this process, so at once.
     *
     * <p>The SDK retries an unreachable Temporal for a minute by itself. The deadline on the call's
     * gRPC context ends that within {@code wait}, while a client is still there to be told.
     *
     * @return empty if the workflow has closed already, and {@code REJECT_DUPLICATE} refused a new
     *     run: the row has the answer
     * @throws UnavailableException if Temporal didn't take it in time
     */
    private static Optional<WorkflowUpdateHandle<StartOutcome>> start(
            TopUpWorkflow workflow, Input input, Duration wait) {
        Context.CancellableContext bounded =
                Context.current()
                        .withDeadlineAfter(wait.toMillis(), TimeUnit.MILLISECONDS, DEADLINES);
        Context previous = bounded.attach();
        try {
            return Optional.of(
                    WorkflowClient.startUpdateWithStart(
                            workflow::awaitStart,
                            UpdateOptions.<StartOutcome>newBuilder()
                                    .setUpdateId(START_UPDATE_ID)
                                    .setWaitForStage(WorkflowUpdateStage.ACCEPTED)
                                    .build(),
                            new WithStartWorkflowOperation<>(workflow::run, input)));
        } catch (WorkflowServiceException e) {
            if (isClosedAlready(e)) {
                return Optional.empty();
            }
            throw new UnavailableException("Temporal could not start Top-up " + input.topUpId(), e);
        } finally {
            bounded.detachAndCancel(previous, null);
        }
    }

    @Override
    public @Nullable String clientSecret(UUID topUpId) {
        try {
            return client.newWorkflowStub(TopUpWorkflow.class, topUpId.toString()).clientSecret();
        } catch (WorkflowException e) {
            // No workflow (an orphaned row, S-19.3, or past retention), or it can't answer now.
            log.info("No client_secret for Top-up {}: {}", topUpId, e.getMessage());
            return null;
        }
    }

    /**
     * One signal per meaning (S-20.1). A closed workflow (or one Temporal no longer knows) is
     * {@code WorkflowNotFoundException}; any other client failure means Temporal can't be reached.
     */
    @Override
    public boolean tell(UUID topUpId, PaymentEvents.Change change, String paymentIntentId) {
        TopUpWorkflow workflow = client.newWorkflowStub(TopUpWorkflow.class, topUpId.toString());
        try {
            switch (change) {
                case SUCCEEDED -> workflow.paymentSucceeded(new PaymentSucceeded(paymentIntentId));
                case CANCELED -> workflow.paymentCanceled(new PaymentCanceled(paymentIntentId));
            }
            return true;
        } catch (WorkflowNotFoundException e) {
            return false;
        } catch (WorkflowServiceException e) {
            throw new UnavailableException("Temporal could not take the signal", e);
        }
    }

    @Override
    public boolean tellRefund(
            UUID topUpId,
            PaymentEvents.RefundChange change,
            String refundId,
            @Nullable String failureReason) {
        TopUpWorkflow workflow = client.newWorkflowStub(TopUpWorkflow.class, topUpId.toString());
        try {
            switch (change) {
                case SUCCEEDED -> workflow.refundSucceeded(new RefundSucceeded(refundId));
                case FAILED -> workflow.refundFailed(new RefundFailed(refundId, failureReason));
                case CANCELED -> workflow.refundCanceled(new RefundCanceled(refundId));
            }
            return true;
        } catch (WorkflowNotFoundException e) {
            return false;
        } catch (WorkflowServiceException e) {
            throw new UnavailableException("Temporal could not take the signal", e);
        }
    }

    /**
     * An Update, so the workflow's validator rejects it unless the refund is held, and the call
     * returns once the row has moved. A rejected Update and a closed workflow both mean "not
     * holding".
     */
    @Override
    public boolean decideHeldRefund(UUID topUpId, HeldRefundDecision decision) {
        TopUpWorkflow workflow = client.newWorkflowStub(TopUpWorkflow.class, topUpId.toString());
        try {
            switch (decision) {
                case HeldRefundDecision.Retry _ -> workflow.retryRefund();
                case HeldRefundDecision.SettleManually settle ->
                        workflow.settleRefundManually(settle.settlement());
            }
            return true;
        } catch (WorkflowUpdateException | WorkflowNotFoundException e) {
            log.info("Top-up {} isn't holding a refund: {}", topUpId, e.getMessage());
            return false;
        } catch (WorkflowServiceException e) {
            throw new UnavailableException("Temporal could not take the decision", e);
        }
    }

    @Override
    public boolean recover(UUID topUpId) {
        try {
            return deadWorkflows.revive(topUpId.toString());
        } catch (WorkflowNotFoundException e) {
            log.info("Temporal remembers no workflow for Top-up {}", topUpId);
            return false;
        } catch (WorkflowServiceException | StatusRuntimeException e) {
            throw new UnavailableException("Temporal could not recover the workflow", e);
        }
    }

    /**
     * Update-With-Start reports a refused start as the server's {@code ALREADY_EXISTS}, not as
     * {@code WorkflowExecutionAlreadyStarted}.
     */
    private static boolean isClosedAlready(WorkflowServiceException e) {
        return e.getCause() instanceof StatusRuntimeException status
                && status.getStatus().getCode() == Status.Code.ALREADY_EXISTS;
    }

    private static StartAnswer answer(StartOutcome outcome) {
        if (outcome.failed()) {
            return new Failed();
        }
        String secret = outcome.clientSecret();
        if (secret != null) {
            return new AwaitingPayment(secret);
        }
        String reason = outcome.refusalReason();
        if (reason == null) {
            throw new IllegalStateException("AwaitStart answered neither a secret nor a refusal");
        }
        return new Refused(reason);
    }
}
