package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.RecordsPage;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.StatementPage;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.Summary;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * One day, both ways (S-24.4), a page per activity (S-24.7): start the run; Stripe's statement page
 * by page; the day's Top-ups, then its Disputes, page by page; finish. Finishing clears what this
 * run didn't see, so it runs only after every page succeeded (S-24.6).
 *
 * <p>Unlike the money workflows, which retry for as long as it takes, a check gives up: each
 * activity retries with backoff for up to {@link #GIVE_UP_AFTER}, then the run alerts a human and
 * fails, unfinished. The next night's second look runs the day again.
 */
@WorkflowImpl(taskQueues = ReconciliationWorkflow.TASK_QUEUE)
public class ReconciliationWorkflowImpl implements ReconciliationWorkflow {

    /** How long one step may keep retrying before the day is given up for tonight. */
    static final Duration GIVE_UP_AFTER = Duration.ofHours(2);

    /** A page makes up to 50 Stripe calls (25 records, two each); each times out in 8 s. */
    static final Duration ONE_ATTEMPT = Duration.ofMinutes(5);

    private final ReconciliationActivities activities =
            Workflow.newActivityStub(
                    ReconciliationActivities.class,
                    ActivityOptions.newBuilder()
                            .setTaskQueue(TASK_QUEUE)
                            .setStartToCloseTimeout(ONE_ATTEMPT)
                            .setScheduleToCloseTimeout(GIVE_UP_AFTER)
                            .setRetryOptions(
                                    RetryOptions.newBuilder()
                                            .setInitialInterval(Duration.ofSeconds(1))
                                            .setBackoffCoefficient(2)
                                            .setMaximumInterval(Duration.ofMinutes(5))
                                            .build())
                            .build());

    @Override
    public Summary check(LocalDate day, Look look) {
        try {
            UUID runId = activities.start(day, look);
            Map<String, Long> fees = new TreeMap<>();
            int lines = 0;
            @Nullable String after = null;
            do {
                StatementPage page = activities.statementPage(runId, day, look, after);
                lines += page.lines();
                page.fees().forEach((currency, minor) -> fees.merge(currency, minor, Long::sum));
                after = page.next();
            } while (after != null);
            int checked =
                    records(cursor -> activities.topUps(runId, day, look, cursor))
                            + records(cursor -> activities.disputes(runId, day, look, cursor));
            Summary summary = activities.finish(runId, day, lines, checked, fees);
            ReconciliationAlerts.finished(day, look, summary);
            return summary;
        } catch (ActivityFailure e) {
            ReconciliationAlerts.failed(day, look, e);
            throw e;
        }
    }

    /** Every page of one kind of record; how many were checked. */
    private static int records(Function<@Nullable String, RecordsPage> page) {
        int checked = 0;
        @Nullable String after = null;
        do {
            RecordsPage next = page.apply(after);
            checked += next.checked();
            after = next.next();
        } while (after != null);
        return checked;
    }
}
