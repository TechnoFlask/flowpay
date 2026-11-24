package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.Summary;
import io.github.technoflask.flowpay.payment.topup.workflow.TopUpWorkflow;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;
import java.time.LocalDate;

/**
 * One run of one day's reconciliation (S-24). Its id is the day's ({@link #idFor}), so two runs of
 * the same day can't overlap; a finished day can be run again (the same report, S-24.6).
 */
@WorkflowInterface
public interface ReconciliationWorkflow {

    String TASK_QUEUE = TopUpWorkflow.TASK_QUEUE;

    static String idFor(LocalDate day) {
        return "reconciliation-" + day;
    }

    /**
     * Compares the day both ways and stores what disagrees.
     *
     * @return what the day has open now
     */
    @WorkflowMethod
    Summary check(LocalDate day, Look look);
}
