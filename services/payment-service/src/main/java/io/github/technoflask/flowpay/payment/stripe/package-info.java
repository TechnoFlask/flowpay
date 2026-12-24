/**
 * Stripe: the only packages that know its SDK. payment-service is the anti-corruption layer facing
 * Stripe (ADR-0001), and this is its outer edge. Each feature's ports are implemented in the
 * sub-package named after it ({@code topup}, {@code dispute}, {@code reconciliation}); here is what
 * they share: the client, the settings, how a call's errors map, how a webhook is verified.
 */
@NullMarked
package io.github.technoflask.flowpay.payment.stripe;

import org.jspecify.annotations.NullMarked;
