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
import io.temporal.client.WorkflowUpdateTimeoutOrCancelledException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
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

    private final WorkflowClient client;
    private final PaymentWindow paymentWindow;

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
        try {
            // Returns once the worker has accepted the Update: payment-service's own worker, in
            // this process, so at once.
            WorkflowUpdateHandle<StartOutcome> update =
                    WorkflowClient.startUpdateWithStart(
                            workflow::awaitStart,
                            UpdateOptions.<StartOutcome>newBuilder()
                                    .setUpdateId(START_UPDATE_ID)
                                    .setWaitForStage(WorkflowUpdateStage.ACCEPTED)
                                    .build(),
                            new WithStartWorkflowOperation<>(workflow::run, input));
            return answer(update.getResultAsync(wait.toMillis(), TimeUnit.MILLISECONDS).get());
        } catch (ExecutionException e) {
            if (e.getCause() instanceof WorkflowUpdateTimeoutOrCancelledException) {
                return new StillWorking();
            }
            throw new IllegalStateException("Top-up " + topUp.id() + " could not start", e);
        } catch (WorkflowServiceException e) {
            if (!isClosedAlready(e)) {
                throw e;
            }
            // Finished or failed already, and REJECT_DUPLICATE refused a new run: the row has
            // the answer.
            log.info("Top-up {}'s workflow is closed; answering from its row", topUp.id());
            return new StillWorking();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new StillWorking();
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
                case RETRY -> workflow.retryRefund();
                case SETTLE_MANUALLY -> workflow.settleRefundManually();
            }
            return true;
        } catch (WorkflowUpdateException | WorkflowNotFoundException e) {
            log.info("Top-up {} isn't holding a refund: {}", topUpId, e.getMessage());
            return false;
        } catch (WorkflowServiceException e) {
            throw new UnavailableException("Temporal could not take the decision", e);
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
