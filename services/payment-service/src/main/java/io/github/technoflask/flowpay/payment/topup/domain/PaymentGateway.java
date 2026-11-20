package io.github.technoflask.flowpay.payment.topup.domain;

import io.github.technoflask.flowpay.money.Money;
import java.util.UUID;

/**
 * The card payment provider, as the top-up needs it (S-19.9). Stripe is one adapter; the workflow
 * tests use a fake. FlowPay never sees card data: the provider's own page element takes the card,
 * and we hold only the provider's ids.
 */
public interface PaymentGateway {

    /**
     * Creates the payment the Customer will confirm in the browser, for exactly this amount, with
     * 3-D Secure required. Idempotent on the top-up id: a retry gets the same payment back, never a
     * second one.
     *
     * @throws PaymentGatewayRejectedException if the provider refused the request itself (a bug or
     *     a misconfiguration, never worth retrying); any other exception is transient
     */
    PaymentIntent createPaymentIntent(UUID topUpId, Money amount);

    /**
     * @param id the provider's id, {@code pi_…}
     * @param clientSecret what the browser needs to confirm this payment; only for the owning
     *     Customer, and never stored (S-19.8)
     */
    record PaymentIntent(String id, String clientSecret) {}
}
