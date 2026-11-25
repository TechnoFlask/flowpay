package io.github.technoflask.flowpay.payment.dispute.workflow;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.UpdateMethod;
import io.temporal.workflow.UpdateValidatorMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * One run per Stripe dispute, its workflow id the dispute id (S-16.15). Started or woken by
 * Signal-With-Start: {@link #run} starts a run if none is running, and {@link #changed} gives it
 * the provider's news, in one call.
 */
@WorkflowInterface
public interface DisputeWorkflow {

    /** payment-service's one task queue, shared with the Top-up workflow. */
    String TASK_QUEUE = TopUpWorkflow.TASK_QUEUE;

    @WorkflowMethod(name = "Dispute")
    void run(Input input);

    /** The dispute as the provider last reported it; a repeat or an older one changes nothing. */
    @SignalMethod(name = "DisputeChanged")
    void changed(News news);

    /**
     * An operator's decision for a money step wallet-service refused for good: the data is fixed,
     * run it again. An Update, so it is rejected unless a step is held, and returns once taken.
     */
    @UpdateMethod(name = "RetryDisputeMoneyStep")
    void retryMoneyStep();

    @UpdateValidatorMethod(updateName = "RetryDisputeMoneyStep")
    void validateRetryMoneyStep();

    /** An operator settled the held money step by hand: leave it out and carry on. */
    @UpdateMethod(name = "SkipDisputeMoneyStep")
    void skipMoneyStep();

    @UpdateValidatorMethod(updateName = "SkipDisputeMoneyStep")
    void validateSkipMoneyStep();

    record Input(String disputeId, UUID topUpId) {}

    /**
     * @param amount a plain decimal string, as amounts travel (ADR-0004)
     * @param evidenceDueBy null when the provider gives no deadline
     */
    record News(
            String disputeId,
            String paymentIntentId,
            UUID topUpId,
            String amount,
            String currency,
            String reason,
            @Nullable Instant evidenceDueBy,
            DisputeStatus status,
            Instant openedAt) {}
}
