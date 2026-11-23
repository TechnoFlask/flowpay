package io.github.technoflask.flowpay.payment.dispute.workflow;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeNews;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeSaga;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeWorkflow.Input;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeWorkflow.News;
import io.temporal.client.BatchRequest;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowServiceException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * {@link DisputeSaga} on Temporal: one Signal-With-Start per event. The workflow-id reuse policy
 * stays at Temporal's default, which lets a run that ended start again (S-22.4, S-22.5).
 */
@Component
@RequiredArgsConstructor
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
