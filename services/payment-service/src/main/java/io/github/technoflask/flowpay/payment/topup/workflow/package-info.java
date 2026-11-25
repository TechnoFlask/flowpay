/**
 * The Top-up on Temporal (ADR-0013): the workflow, the activities it calls on payment-service's own
 * worker (the row, the payment provider), and the client side the request handler uses ({@link
 * io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga}). wallet-service's activities are
 * called through the shared contract in {@code contracts.activities.wallet}.
 */
@NullMarked
package io.github.technoflask.flowpay.payment.topup.workflow;

import org.jspecify.annotations.NullMarked;
