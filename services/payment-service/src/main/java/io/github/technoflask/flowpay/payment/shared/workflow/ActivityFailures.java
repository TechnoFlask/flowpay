package io.github.technoflask.flowpay.payment.shared.workflow;

import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** A failed step in a human's words, for the workflows' alerts. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ActivityFailures {

    /** Which step broke and why, such as {@code CancelFunding, FundingNotFound: no such …}. */
    public static String describe(ActivityFailure failure) {
        String why =
                failure.getCause() instanceof ApplicationFailure cause
                        ? cause.getType() + ": " + cause.getOriginalMessage()
                        : String.valueOf(failure.getCause());
        return failure.getActivityType() + ", " + why;
    }
}
