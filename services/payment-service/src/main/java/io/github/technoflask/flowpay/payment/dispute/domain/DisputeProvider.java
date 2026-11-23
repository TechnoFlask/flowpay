package io.github.technoflask.flowpay.payment.dispute.domain;

import org.jspecify.annotations.Nullable;

/**
 * The payment provider's side of a dispute: where it stands now, asked by the Dispute workflow when
 * no webhook has come for a while (S-22.7). Stripe is one adapter.
 */
public interface DisputeProvider {

    /**
     * The dispute as the provider reports it now.
     *
     * @throws RejectedException if the provider refuses the request outright (an unknown id, a bad
     *     key); asking again won't help. Any other failure is transient
     */
    Reported fetch(String disputeId);

    /**
     * @param status ours, or null for a provider status our mapping doesn't know (S-22.12)
     * @param statusAsSent the provider's own word, for the alert
     */
    record Reported(@Nullable DisputeStatus status, String statusAsSent) {}

    /** The provider refused the request itself; the same request would be refused again. */
    class RejectedException extends RuntimeException {
        public RejectedException(@Nullable String message, @Nullable Throwable cause) {
            super(message, cause);
        }
    }
}
