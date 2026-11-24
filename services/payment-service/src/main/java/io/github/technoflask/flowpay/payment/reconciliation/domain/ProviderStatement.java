package io.github.technoflask.flowpay.payment.reconciliation.domain;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The payment provider's side of the reconciliation (S-24): its statement of money movements for a
 * window, and each object looked up by its id. Stripe is one adapter.
 *
 * <p>Every method may throw {@link RejectedException} when the provider refuses the request
 * outright (a bad key); asking again won't help. Any other failure is transient.
 */
public interface ProviderStatement {

    /** How many lines one page asks for: Stripe's maximum. */
    int PAGE_SIZE = 100;

    /**
     * One page of the money movements created in {@code [from, to)}, oldest first by the provider's
     * order. Movements of other kinds (payouts, fees) are left out.
     *
     * @param after the previous page's cursor; null for the first page
     */
    Page page(Instant from, Instant to, @Nullable String after);

    /** The PaymentIntent's payment; empty if the provider has no such PaymentIntent. */
    Optional<Payment> payment(String paymentIntentId);

    /** The refund; empty if the provider has no such refund. */
    Optional<Refund> refund(String refundId);

    /** The dispute; empty if the provider has no such dispute. */
    Optional<Dispute> dispute(String disputeId);

    /**
     * @param lines the page's movements of the kinds the check reads
     * @param next the cursor for the next page; null when this was the last
     */
    record Page(List<Line> lines, @Nullable String next) {

        public Page {
            lines = List.copyOf(lines);
        }
    }

    /**
     * One money movement.
     *
     * @param id the provider's id for the line ({@code txn_…})
     * @param objectId the moved object's own id: the charge, refund or dispute
     * @param paymentIntentId the PaymentIntent the object belongs to; null if it names none
     * @param amount the object's own amount and currency
     * @param fee the provider's fee on this line, in the balance's currency (information only)
     */
    record Line(
            String id,
            LineCategory category,
            String objectId,
            @Nullable String paymentIntentId,
            ProviderAmount amount,
            ProviderAmount fee) {

        public Line {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(objectId, "objectId");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(fee, "fee");
        }
    }

    /**
     * @param succeeded the card was charged
     * @param received what was charged
     */
    record Payment(boolean succeeded, ProviderAmount received) {}

    record Refund(RefundStatus status, ProviderAmount amount) {}

    enum RefundStatus {
        PENDING,
        SUCCEEDED,
        FAILED,
        CANCELED
    }

    /**
     * @param status ours, or null for a provider status our mapping doesn't know (S-22.12)
     * @param statusAsSent the provider's own word, for the human
     */
    record Dispute(@Nullable DisputeStatus status, String statusAsSent, ProviderAmount amount) {}

    /** The provider refused the request itself; the same request would be refused again. */
    class RejectedException extends RuntimeException {
        public RejectedException(@Nullable String message, @Nullable Throwable cause) {
            super(message, cause);
        }
    }
}
