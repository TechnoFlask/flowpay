package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.RecordsPage;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.StatementPage;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.Summary;
import io.temporal.activity.ActivityInterface;
import io.temporal.activity.ActivityMethod;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * {@link ReconcileDay}'s steps as activities, one page each (S-24.7). A request Stripe refuses
 * outright fails non-retryable; anything else Temporal retries.
 */
@ActivityInterface
public interface ReconciliationActivities {

    @ActivityMethod(name = "StartReconciliationRun")
    UUID start(LocalDate day, Look look);

    @ActivityMethod(name = "CheckStatementPage")
    StatementPage statementPage(UUID runId, LocalDate day, Look look, @Nullable String after);

    @ActivityMethod(name = "CheckTopUpsPage")
    RecordsPage topUps(UUID runId, LocalDate day, Look look, @Nullable String after);

    @ActivityMethod(name = "CheckDisputesPage")
    RecordsPage disputes(UUID runId, LocalDate day, Look look, @Nullable String after);

    @ActivityMethod(name = "FinishReconciliationRun")
    Summary finish(
            UUID runId, LocalDate day, int stripeLines, int recordsChecked, Map<String, Long> fees);
}
