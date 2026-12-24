package io.github.technoflask.flowpay.payment.topup.workflow;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** How the top-up workflow calls its activities: one set of options for all of them. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ActivityStubs {

    /**
     * Transient failures retry with backoff for as long as it takes (S-18.10): 1 s, doubling, at
     * most a minute apart. A broken invariant comes back non-retryable and stops at once.
     */
    private static final RetryOptions RETRY =
            RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(1))
                    .setBackoffCoefficient(2)
                    .setMaximumInterval(Duration.ofMinutes(1))
                    .build();

    /** A stub for {@code type} on {@code taskQueue}; call only from workflow code. */
    public static <T> T of(Class<T> type, String taskQueue) {
        return Workflow.newActivityStub(
                type,
                ActivityOptions.newBuilder()
                        .setTaskQueue(taskQueue)
                        .setStartToCloseTimeout(Duration.ofSeconds(10))
                        .setRetryOptions(RETRY)
                        .build());
    }
}
