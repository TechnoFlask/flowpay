package io.github.technoflask.flowpay.payment.topup.domain;

import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.AWAITING_PAYMENT;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.CANCELLED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.CREATED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.DISPUTED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.FAILED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.FUNDED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.PAID;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.REFUNDED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.REFUNDED_MANUALLY;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.REFUNDING;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.REFUND_FAILED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.REFUND_NEEDS_ATTENTION;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.REFUSED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The transition table of S-19.4, with #52's FAILED and CANCELLED (S-20.5, S-20.7) and #53's refund
 * states (S-21, S-21.14).
 */
class TopUpStateTest {

    @Test
    void movesOnlyAlongTheMap() {
        assertThat(allowedFrom(CREATED))
                .containsExactlyInAnyOrder(REFUSED, FAILED, AWAITING_PAYMENT);
        assertThat(allowedFrom(AWAITING_PAYMENT)).containsExactlyInAnyOrder(PAID, CANCELLED);
        assertThat(allowedFrom(PAID))
                .containsExactlyInAnyOrder(FUNDED, REFUNDING, REFUND_NEEDS_ATTENTION);
        assertThat(allowedFrom(REFUNDING))
                .containsExactlyInAnyOrder(
                        REFUNDED, REFUND_FAILED, DISPUTED, REFUND_NEEDS_ATTENTION);
        // A held refund is retried or paid by hand (S-21.14).
        assertThat(allowedFrom(REFUND_NEEDS_ATTENTION))
                .containsExactlyInAnyOrder(REFUNDING, REFUNDED_MANUALLY);
        // A card refund can still fail after it succeeded (S-21.6).
        assertThat(allowedFrom(REFUNDED)).containsExactly(REFUND_FAILED);
        assertThat(allowedFrom(REFUND_FAILED)).containsExactly(REFUNDED_MANUALLY);
    }

    @Test
    void theEndingsAreFinal() {
        assertThat(EnumSet.allOf(TopUpState.class).stream().filter(TopUpState::isFinal))
                .containsExactlyInAnyOrder(
                        REFUSED, FAILED, FUNDED, CANCELLED, DISPUTED, REFUNDED_MANUALLY);
    }

    /** Only the start's two waiting states need the workflow to answer a repeated request. */
    @Test
    void everythingButCreatedAndAwaitingPaymentIsPastTheStart() {
        assertThat(EnumSet.allOf(TopUpState.class).stream().filter(s -> !s.isPastStart()))
                .containsExactlyInAnyOrder(CREATED, AWAITING_PAYMENT);
    }

    /**
     * A Wallet's money is never refunded by this saga: that's a dispute (#54). Only a charge the
     * Wallet declined is, the first time or on a retry.
     */
    @Test
    void onlyAPaidTopUpIsRefunded() {
        assertThat(EnumSet.allOf(TopUpState.class).stream().filter(s -> s.canMoveTo(REFUNDING)))
                .containsExactlyInAnyOrder(PAID, REFUND_NEEDS_ATTENTION);
    }

    /** Where the workflow may be holding a refund, so where an operator's decision is sent. */
    @Test
    void aRefundMayBeHeldFromPaidOrRefundingOrInTheHold() {
        assertThat(EnumSet.allOf(TopUpState.class).stream().filter(TopUpState::mayHoldRefund))
                .containsExactlyInAnyOrder(PAID, REFUNDING, REFUND_NEEDS_ATTENTION);
    }

    /** Late news agrees with a row that has moved on since, and only with one that could have. */
    @Test
    void aStateIsAtOrAfterTheOnesThatLeadToIt() {
        assertThat(PAID.isAtOrAfter(PAID)).isTrue();
        assertThat(FUNDED.isAtOrAfter(PAID)).isTrue();
        assertThat(REFUND_FAILED.isAtOrAfter(REFUNDED)).isTrue();
        assertThat(REFUNDED_MANUALLY.isAtOrAfter(PAID)).isTrue();
        assertThat(FUNDED.isAtOrAfter(CANCELLED)).isFalse();
        assertThat(CANCELLED.isAtOrAfter(PAID)).isFalse();
        assertThat(REFUNDED.isAtOrAfter(REFUND_FAILED)).isFalse();
        assertThat(FUNDED.isAtOrAfter(REFUNDING)).isFalse();
    }

    /** REFUNDING and REFUND_NEEDS_ATTENTION lead to each other: each is after the other. */
    @Test
    void theRetriedRefundsLoopEnds() {
        assertThat(REFUNDING.isAtOrAfter(REFUND_NEEDS_ATTENTION)).isTrue();
        assertThat(REFUND_NEEDS_ATTENTION.isAtOrAfter(REFUNDING)).isTrue();
        assertThat(PAID.isAtOrAfter(REFUNDING)).isFalse();
    }

    @Test
    void neverMovesBackOrSkipsAStep() {
        assertThat(PAID.canMoveTo(AWAITING_PAYMENT)).isFalse();
        assertThat(CREATED.canMoveTo(PAID)).isFalse();
        assertThat(AWAITING_PAYMENT.canMoveTo(FUNDED)).isFalse();
        assertThat(CREATED.canMoveTo(CREATED)).isFalse();
        // Once charged, a Top-up can't be cancelled: only #53's refund undoes a payment.
        assertThat(PAID.canMoveTo(CANCELLED)).isFalse();
        assertThat(CREATED.canMoveTo(CANCELLED)).isFalse();
    }

    private static Set<TopUpState> allowedFrom(TopUpState from) {
        Set<TopUpState> allowed = EnumSet.noneOf(TopUpState.class);
        for (TopUpState to : TopUpState.values()) {
            if (from.canMoveTo(to)) {
                allowed.add(to);
            }
        }
        return allowed;
    }
}
