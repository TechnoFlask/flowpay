/**
 * payment-service: moves money between FlowPay and outside payment providers (Stripe). Each top-up
 * is a saga run by a Temporal workflow on this service's worker (ADR-0013); it asks wallet-service,
 * which alone owns money (ADR-0001), to credit the Wallet through the activities in {@code
 * contracts.activities.wallet}.
 */
@NullMarked
package io.github.technoflask.flowpay.payment;

import org.jspecify.annotations.NullMarked;
