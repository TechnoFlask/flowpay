package io.github.technoflask.flowpay.payment.topup.domain;

import io.github.technoflask.flowpay.money.Money;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The card payment provider, as the top-up needs it (S-19.9). Stripe is one adapter; the workflow
 * tests use a fake. FlowPay never sees card data: the provider's own page element takes the card,
 * and we hold only the provider's ids.
 */
public interface PaymentGateway {

    /**
     * Creates the payment the Customer will confirm in the browser, for exactly this amount, with
     * 3-D Secure wherever the card's rules ask for it. Idempotent on the top-up id: a retry gets
     * the same payment back, never a second one.
     *
     * @throws PaymentGatewayRejectedException if the provider refused the request itself (a bug or
     *     a misconfiguration, never worth retrying); any other exception is transient
     */
    PaymentIntent createPaymentIntent(UUID topUpId, Money amount);

    /**
     * Asks the provider to cancel the payment, and answers with its status afterwards (S-18.10).
     * The provider decides: a payment that already succeeded, or is processing, can't be cancelled,
     * and the answer says so. Cancelling one that is already cancelled answers {@code CANCELED}.
     *
     * @throws PaymentGatewayRejectedException if the provider refused the request itself
     */
    PaymentStatus cancelPaymentIntent(String paymentIntentId);

    /**
     * The payment's status now, from the provider: the truth when a webhook may be lost (S-20.4).
     *
     * @throws PaymentGatewayRejectedException if the provider refused the request itself
     */
    PaymentStatus paymentStatus(String paymentIntentId);

    /**
     * Refunds the payment in full (S-21.4). Idempotent twice over: on the top-up id while the
     * provider remembers the key, and on the money after that, since a full refund can't be made
     * twice. A payment that is already refunded (by a human, or by a retry the provider forgot)
     * answers with the refund that did it, for the workflow to adopt.
     *
     * @throws ChargeDisputedException if the Customer disputed the charge: no refund is made
     * @throws PaymentGatewayRejectedException if the provider refused the request itself
     */
    Refund refund(UUID topUpId, String paymentIntentId);

    /**
     * The refund now, from the provider: the truth when a webhook may be lost (S-21.7).
     *
     * @throws PaymentGatewayRejectedException if the provider refused the request itself
     */
    Refund refundStatus(String refundId);

    /**
     * Every refund the provider has for the payment, newest first: ours, or a human's from the
     * provider's dashboard. Read before the Customer is paid outside the provider.
     *
     * @throws PaymentGatewayRejectedException if the provider refused the request itself
     * @throws PaymentGatewayUnavailableException if the provider can't be asked now
     */
    List<Refund> refunds(String paymentIntentId);

    /** Where a refund is at the provider, in the words the workflow branches on. */
    enum RefundStatus {
        /** Sent, outcome unknown: for cards, mostly our provider balance can't cover it yet. */
        PENDING,
        /** The provider sent it to the card's bank. A card refund can still fail later. */
        SUCCEEDED,
        /** The card's bank couldn't take it; the money is back in our provider balance. */
        FAILED,
        /** A human stopped it from the provider's dashboard; the money never left. */
        CANCELED
    }

    /**
     * @param id the provider's id, {@code re_…}
     * @param failureReason the provider's own words for a failed or cancelled refund, for the alert
     *     only, never the API (S-21.3); else null
     */
    record Refund(String id, RefundStatus status, @Nullable String failureReason) {

        /**
         * The money went back to the Customer, or is on its way. Not named {@code isLive}: that
         * would be written into the workflow's history as a field.
         */
        public boolean live() {
            return status == RefundStatus.PENDING || status == RefundStatus.SUCCEEDED;
        }
    }

    /** Where a payment is at the provider, in the words the workflow branches on. */
    enum PaymentStatus {
        /** The Customer hasn't paid yet: no card, a declined card, or 3-D Secure pending. */
        AWAITING_CUSTOMER,
        /** The provider has the payment but doesn't know the outcome yet. */
        PROCESSING,
        /** The card was charged. */
        SUCCEEDED,
        /** Cancelled: no card will ever be charged for it. */
        CANCELED
    }

    /**
     * @param id the provider's id, {@code pi_…}
     * @param clientSecret what the browser needs to confirm this payment; only for the owning
     *     Customer, and never stored (S-19.8)
     */
    record PaymentIntent(String id, String clientSecret) {}
}
