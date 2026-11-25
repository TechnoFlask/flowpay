/**
 * Stripe, behind the Top-up's {@link
 * io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway} port (S-19.9): the only
 * package that knows Stripe's SDK. payment-service is the anti-corruption layer facing Stripe
 * (ADR-0001), and this is its outer edge.
 */
@NullMarked
package io.github.technoflask.flowpay.payment.stripe;

import org.jspecify.annotations.NullMarked;
