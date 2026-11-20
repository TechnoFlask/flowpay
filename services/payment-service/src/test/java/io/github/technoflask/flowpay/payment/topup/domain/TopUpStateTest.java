package io.github.technoflask.flowpay.payment.topup.domain;

import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.AWAITING_PAYMENT;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.CANCELLED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.CREATED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.FAILED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.FUNDED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.PAID;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.REFUSED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The transition table of S-19.4, with #52's FAILED and CANCELLED (S-20.5, S-20.7). */
class TopUpStateTest {

    @Test
    void movesOnlyAlongTheMap() {
        assertThat(allowedFrom(CREATED))
                .containsExactlyInAnyOrder(REFUSED, FAILED, AWAITING_PAYMENT);
        assertThat(allowedFrom(AWAITING_PAYMENT)).containsExactlyInAnyOrder(PAID, CANCELLED);
        assertThat(allowedFrom(PAID)).containsExactly(FUNDED);
    }

    @Test
    void refusedFailedFundedAndCancelledAreFinal() {
        assertThat(EnumSet.allOf(TopUpState.class).stream().filter(TopUpState::isFinal))
                .containsExactlyInAnyOrder(REFUSED, FAILED, FUNDED, CANCELLED);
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
