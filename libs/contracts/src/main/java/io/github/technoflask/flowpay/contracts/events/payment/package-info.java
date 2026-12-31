/**
 * Events payment-service publishes: a dispute's outcome, on {@code flowpay.payment.dispute}, and a
 * refunded Top-up, on {@code flowpay.payment.top-up}. Both are keyed by the Top-up's id (also
 * {@code ce_subject}).
 *
 * <p>One event per meaning: a consumer switches on the type and never reads a {@code from → to}
 * pair. Inquiries and dropped disputes publish nothing, and neither does a write that changes no
 * status, so a redelivered webhook or a retried activity adds no event.
 *
 * <p>For a dispute, the Top-up id is only the key, chosen so that one dispute's events stay in
 * order (a dispute belongs to one Top-up). It isn't in a dispute's payload; consumers identify a
 * dispute by {@code disputeId}.
 */
@NullMarked
package io.github.technoflask.flowpay.contracts.events.payment;

import org.jspecify.annotations.NullMarked;
