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
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.REFUSED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The transition table of S-19.4, with #52's FAILED and CANCELLED (S-20.5, S-20.7) and #53's refund
 * states (S-21).
 */
class TopUpStateTest {

    @Test
    void movesOnlyAlongTheMap() {
        assertThat(allowedFrom(CREATED))
                .containsExactlyInAnyOrder(REFUSED, FAILED, AWAITING_PAYMENT);
        assertThat(allowedFrom(AWAITING_PAYMENT)).containsExactlyInAnyOrder(PAID, CANCELLED);
        assertThat(allowedFrom(PAID)).containsExactlyInAnyOrder(FUNDED, REFUNDING);
        assertThat(allowedFrom(REFUNDING))
                .containsExactlyInAnyOrder(REFUNDED, REFUND_FAILED, DISPUTED);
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

    /** A Wallet's money is never refunded by this saga: that's a dispute (#54). */
    @Test
    void onlyAPaidTopUpIsRefunded() {
        assertThat(EnumSet.allOf(TopUpState.class).stream().filter(s -> s.canMoveTo(REFUNDING)))
                .containsExactly(PAID);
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
