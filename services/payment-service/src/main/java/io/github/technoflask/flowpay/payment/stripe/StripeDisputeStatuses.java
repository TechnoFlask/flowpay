package io.github.technoflask.flowpay.payment.stripe;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** Stripe's dispute statuses in ours, for every adapter that reads a dispute. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class StripeDisputeStatuses {

    /**
     * Stripe's ten statuses in our five; null for one Stripe adds later, which a human maps (adding
     * an enum value is a backward-compatible change for Stripe, so it can come unannounced).
     */
    public static @Nullable DisputeStatus ours(@Nullable String stripeStatus) {
        return switch (String.valueOf(stripeStatus)) {
            case "warning_needs_response", "warning_under_review" -> DisputeStatus.INQUIRY;
            case "needs_response", "under_review", "appeal_needs_response", "appeal_under_review" ->
                    DisputeStatus.OPEN;
            case "won" -> DisputeStatus.WON;
            case "lost" -> DisputeStatus.LOST;
            case "warning_closed", "prevented" -> DisputeStatus.DROPPED;
            default -> null;
        };
    }
}
