/**
 * payment-service: moves money between FlowPay and outside payment providers (Stripe). Three jobs:
 *
 * <ul>
 *   <li>{@code topup}: each top-up is a saga run by a Temporal workflow on this service's worker
 *       (ADR-0013). It asks wallet-service, which alone owns money (ADR-0001), to credit the Wallet
 *       through the activities in {@code contracts.activities.wallet};
 *   <li>{@code dispute}: a Customer disputes a charge with their bank. Stripe's webhooks drive a
 *       workflow that holds the money through wallet-service, then releases or forfeits it;
 *   <li>{@code reconciliation}: every night, our records against Stripe's statement, both ways.
 * </ul>
 */
@NullMarked
package io.github.technoflask.flowpay.payment;

import org.jspecify.annotations.NullMarked;
