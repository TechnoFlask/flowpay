package io.github.technoflask.flowpay.payment.dispute.workflow;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeNews;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeSaga;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeWorkflow.Input;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeWorkflow.News;
import io.temporal.client.BatchRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowServiceException;
import io.temporal.client.WorkflowUpdateException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * {@link DisputeSaga} on Temporal: one Signal-With-Start per event. The workflow-id reuse policy
 * stays at Temporal's default, which lets a run that ended start again (S-22.4, S-22.5).
 */
@Component
@RequiredArgsConstructor
@Slf4j
class TemporalDisputeSaga implements DisputeSaga {

    private final WorkflowClient client;

    @Override
    public void tell(DisputeNews news) {
        DisputeWorkflow workflow =
                client.newWorkflowStub(
                        DisputeWorkflow.class,
                        WorkflowOptions.newBuilder()
                                .setWorkflowId(news.disputeId())
                                .setTaskQueue(DisputeWorkflow.TASK_QUEUE)
                                .build());
        BatchRequest request = client.newSignalWithStartRequest();
        request.add(workflow::run, new Input(news.disputeId(), news.topUpId()));
        request.add(workflow::changed, wire(news));
        try {
            client.signalWithStart(request);
        } catch (WorkflowServiceException e) {
            throw new UnavailableException("Temporal could not take the dispute's news", e);
        }
    }

    /**
     * An Update, so the workflow's validator rejects it unless a step is held, and the call returns
     * once the workflow has taken it. A rejected Update and a closed run both mean "not holding".
     */
    @Override
    public boolean decideHeldStep(String disputeId, HeldStepDecision decision) {
        DisputeWorkflow workflow = client.newWorkflowStub(DisputeWorkflow.class, disputeId);
        try {
            switch (decision) {
                case RETRY -> workflow.retryMoneyStep();
                case SKIP -> workflow.skipMoneyStep();
            }
            return true;
        } catch (WorkflowUpdateException | WorkflowNotFoundException e) {
            log.info("Dispute {} isn't holding a money step: {}", disputeId, e.getMessage());
            return false;
        } catch (WorkflowServiceException e) {
            throw new UnavailableException("Temporal could not take the decision", e);
        }
    }

    private static News wire(DisputeNews news) {
        return new News(
                news.disputeId(),
                news.paymentIntentId(),
                news.topUpId(),
                news.amount().toPlainString(),
                news.amount().currency().name(),
                news.reason(),
                news.evidenceDueBy(),
                news.status(),
                news.openedAt());
    }
}
