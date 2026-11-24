package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

/**
 * What the nightly Schedule starts (S-24.4): yesterday's first look and the day before's second,
 * each its own {@link ReconciliationWorkflow}.
 */
@WorkflowInterface
public interface NightlyReconciliationWorkflow {

    String SCHEDULE_ID = "reconciliation-nightly";

    /**
     * @param zone the zone whose calendar days are checked (S-24.8): an argument, since workflow
     *     code can't read the service's configuration
     */
    @WorkflowMethod
    void run(String zone);
}
