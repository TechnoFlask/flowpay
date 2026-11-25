package io.github.technoflask.flowpay.payment.topup.workflow;

import java.time.Duration;

/**
 * How long a Customer has to pay for a top-up (S-16.9, S-25.5): checked once, when the service
 * starts, then handed to each new workflow in its {@link TopUpWorkflow.Input}. The workflow never
 * reads configuration itself, which keeps its replay deterministic.
 *
 * <p>Two bounds, because a wrong value cancels real payments while Customers are still paying:
 *
 * <ul>
 *   <li>never under {@link #FLOOR}, anywhere;
 *   <li>never under {@link #DEFAULT} outside the {@code local} and {@code e2e} profiles, where a
 *       short window only exists so a test needn't wait minutes for the timeout path.
 * </ul>
 *
 * @param value the window every new top-up gets
 */
public record PaymentWindow(Duration value) {

    /** What production uses, and what a workflow started without a window falls back to. */
    public static final Duration DEFAULT = Duration.ofMinutes(5);

    /** Shorter than this, even a test Customer can't confirm a card. */
    public static final Duration FLOOR = Duration.ofSeconds(10);

    /**
     * @param shortAllowed whether this environment may run a window under {@link #DEFAULT}: only
     *     {@code local} and {@code e2e}
     * @throws IllegalStateException if {@code value} breaks a bound, so the service doesn't start
     */
    public static PaymentWindow checked(Duration value, boolean shortAllowed) {
        if (value.compareTo(FLOOR) < 0) {
            throw new IllegalStateException(
                    "flowpay.top-ups.payment-window is " + value + ", under the floor of " + FLOOR);
        }
        if (value.compareTo(DEFAULT) < 0 && !shortAllowed) {
            throw new IllegalStateException(
                    "flowpay.top-ups.payment-window is "
                            + value
                            + ": a window under "
                            + DEFAULT
                            + " is allowed only in the local and e2e profiles");
        }
        return new PaymentWindow(value);
    }
}
