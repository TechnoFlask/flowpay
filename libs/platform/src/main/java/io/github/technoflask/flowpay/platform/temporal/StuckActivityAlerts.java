package io.github.technoflask.flowpay.platform.temporal;

import io.github.technoflask.flowpay.platform.Alerts;
import io.github.technoflask.flowpay.platform.constraints.DatabaseErrors;
import io.temporal.activity.ActivityExecutionContext;
import io.temporal.activity.ActivityInfo;
import io.temporal.common.interceptors.ActivityInboundCallsInterceptor;
import io.temporal.common.interceptors.ActivityInboundCallsInterceptorBase;
import io.temporal.common.interceptors.WorkerInterceptorBase;
import io.temporal.failure.ApplicationFailure;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;

/**
 * Tells a human about a workflow's step whose retries never pass. An outage is retried for as long
 * as it takes (ADR-0013), silently; most pass within minutes. One that has failed for {@link
 * #STUCK_AFTER} may be a failure no retry will ever heal, with a Customer's money waiting behind
 * it: an alert, then one per {@link #REMINDER} while it goes on, never one per retry.
 *
 * <p>Left out, since someone else already tells a human:
 *
 * <ul>
 *   <li>a failure marked non-retryable: it goes back to the workflow, which decides;
 *   <li>a step that gives up within a day (a limit for all its attempts): its workflow hears of it.
 * </ul>
 *
 * <p>It sees attempts, so it needs a worker that makes them: a service that is down, or a Temporal
 * that is, is the infrastructure's own alarm. When it last alerted is kept in memory: a restart may
 * repeat an alert early, never lose one.
 */
@RequiredArgsConstructor
@Slf4j
public class StuckActivityAlerts extends WorkerInterceptorBase {

    static final Duration STUCK_AFTER = Duration.ofMinutes(15);
    static final Duration REMINDER = Duration.ofHours(24);

    private final Clock clock;

    /** When each stuck step last alerted. A step that heals, or is long gone, is dropped. */
    private final Map<Step, Instant> alerted = new ConcurrentHashMap<>();

    /** One activity of one workflow run, whatever its attempt. */
    private record Step(String workflowId, String runId, String activityId) {

        static Step of(ActivityInfo info) {
            return new Step(info.getWorkflowId(), info.getWorkflowRunId(), info.getActivityId());
        }
    }

    @Override
    public ActivityInboundCallsInterceptor interceptActivity(ActivityInboundCallsInterceptor next) {
        return new Watched(next);
    }

    private void failed(ActivityInfo info, RuntimeException failure) {
        if (isSomeoneElses(info, failure)) {
            return;
        }
        Instant now = clock.instant();
        Duration failing =
                Duration.between(Instant.ofEpochMilli(info.getScheduledTimestamp()), now);
        if (failing.compareTo(STUCK_AFTER) < 0 || !isAlertDue(Step.of(info), now)) {
            return;
        }
        log.error(
                Alerts.ALERT,
                "{} {}: its step {} has failed for {} minutes (attempt {}) and is still retried:"
                        + " {}. Nothing after it happens until it passes; if this is no outage, fix"
                        + " the cause and the next retry moves on by itself",
                info.getWorkflowType(),
                info.getWorkflowId(),
                info.getActivityType(),
                failing.toMinutes(),
                info.getAttempt(),
                describe(failure));
    }

    /** A database failure's messages carry row values, so they are never logged (ADR-0007). */
    private static String describe(RuntimeException failure) {
        return DatabaseErrors.isDatabaseError(failure)
                ? DatabaseErrors.summary(failure)
                : failure.toString();
    }

    /** An attempt that outlived its limit was given up by Temporal, which ignores its answer. */
    private void returned(ActivityInfo info, Duration took) {
        Duration limit = info.getStartToCloseTimeout();
        if (!limit.isZero() && took.compareTo(limit) >= 0) {
            failed(
                    info,
                    new IllegalStateException(
                            "it takes "
                                    + took.toSeconds()
                                    + " s, longer than its limit of "
                                    + limit.toSeconds()
                                    + " s"));
            return;
        }
        passed(info);
    }

    private void passed(ActivityInfo info) {
        if (alerted.remove(Step.of(info)) != null) {
            log.info(
                    "{} {}: its step {} passed on attempt {}",
                    info.getWorkflowType(),
                    info.getWorkflowId(),
                    info.getActivityType(),
                    info.getAttempt());
        }
    }

    private static boolean isSomeoneElses(ActivityInfo info, RuntimeException failure) {
        return givesUpSoon(info)
                || (failure instanceof ApplicationFailure application
                        && application.isNonRetryable());
    }

    /** No limit arrives as zero, or as the workflow's own, which may be years. */
    private static boolean givesUpSoon(ActivityInfo info) {
        Duration limit = info.getScheduleToCloseTimeout();
        return !limit.isZero() && limit.compareTo(REMINDER) <= 0;
    }

    /** Records the alert if one is due, so two attempts at once can't both send it. */
    private boolean isAlertDue(Step step, Instant now) {
        // A step still failing alerts at least once a REMINDER, so an older entry is a dead one.
        alerted.values().removeIf(at -> at.isBefore(now.minus(REMINDER.multipliedBy(2))));
        boolean[] due = {false};
        alerted.compute(
                step,
                (key, last) -> {
                    due[0] = last == null || !now.isBefore(last.plus(REMINDER));
                    return due[0] ? now : last;
                });
        return due[0];
    }

    /** One attempt at one activity. */
    private final class Watched extends ActivityInboundCallsInterceptorBase {

        private @Nullable ActivityInfo info;

        private Watched(ActivityInboundCallsInterceptor next) {
            super(next);
        }

        @Override
        public void init(ActivityExecutionContext context) {
            info = context.getInfo();
            super.init(context);
        }

        @Override
        public ActivityOutput execute(ActivityInput input) {
            ActivityInfo current = info;
            Instant started = clock.instant();
            try {
                ActivityOutput output = super.execute(input);
                if (current != null) {
                    returned(current, Duration.between(started, clock.instant()));
                }
                return output;
            } catch (RuntimeException e) {
                if (current != null) {
                    failed(current, e);
                }
                throw e;
            }
        }
    }
}
