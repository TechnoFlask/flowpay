/**
 * The Top-up: its states and their transitions, its rules (the minimum, the currency), and the two
 * ports it needs, the payment provider ({@link
 * io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway}) and the workflow ({@link
 * io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga}). Plain Java (ADR-0005).
 */
@NullMarked
package io.github.technoflask.flowpay.payment.topup.domain;

import org.jspecify.annotations.NullMarked;
