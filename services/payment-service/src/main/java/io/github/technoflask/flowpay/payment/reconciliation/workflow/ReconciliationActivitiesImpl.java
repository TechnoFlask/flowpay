package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.RecordsPage;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.StatementPage;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.Summary;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.ActivityImpl;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Maps each activity to {@link ReconcileDay}; Stripe refusing a request fails non-retryable. */
@Component
@ActivityImpl(taskQueues = ReconciliationWorkflow.TASK_QUEUE)
@RequiredArgsConstructor
@Slf4j
public class ReconciliationActivitiesImpl implements ReconciliationActivities {

    static final String STRIPE_REJECTED = "ReconciliationStripeRejected";

    private final ReconcileDay reconcile;

    @Override
    public UUID start(LocalDate day, Look look) {
        return reconcile.start(day, look);
    }

    @Override
    public StatementPage statementPage(
            UUID runId, LocalDate day, Look look, @Nullable String after) {
        return guarded(() -> reconcile.statementPage(runId, day, look, after));
    }

    @Override
    public RecordsPage topUps(UUID runId, LocalDate day, Look look, @Nullable String after) {
        return guarded(() -> reconcile.topUps(runId, day, look, after));
    }

    @Override
    public RecordsPage disputes(UUID runId, LocalDate day, Look look, @Nullable String after) {
        return guarded(() -> reconcile.disputes(runId, day, look, after));
    }

    @Override
    public Summary finish(
            UUID runId,
            LocalDate day,
            int stripeLines,
            int recordsChecked,
            Map<String, Long> fees) {
        return reconcile.finish(runId, day, stripeLines, recordsChecked, fees);
    }

    private static <T> T guarded(Supplier<T> call) {
        try {
            return call.get();
        } catch (ProviderStatement.RejectedException e) {
            log.warn("Reconciliation activity failed, not retryable: {}", e.getMessage());
            throw ApplicationFailure.newNonRetryableFailureWithCause(
                    e.getMessage(), STRIPE_REJECTED, e);
        }
    }
}
