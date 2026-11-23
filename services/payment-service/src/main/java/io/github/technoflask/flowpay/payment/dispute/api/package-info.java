/**
 * The Dispute's HTTP edge: Stripe's dispute webhook endpoint, kept apart from the top-up one so
 * that {@code topup} never needs to know disputes exist. No business rule lives here.
 */
@NullMarked
package io.github.technoflask.flowpay.payment.dispute.api;

import org.jspecify.annotations.NullMarked;
