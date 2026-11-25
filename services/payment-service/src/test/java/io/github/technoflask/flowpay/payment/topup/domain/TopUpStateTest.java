package io.github.technoflask.flowpay.payment.topup.domain;

import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.AWAITING_PAYMENT;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.CREATED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.FUNDED;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.PAID;
import static io.github.technoflask.flowpay.payment.topup.domain.TopUpState.REFUSED;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The transition table of S-19.4, as #51 builds it. */
class TopUpStateTest {

    @Test
    void movesOnlyAlongTheMap() {
        assertThat(allowedFrom(CREATED)).containsExactlyInAnyOrder(REFUSED, AWAITING_PAYMENT);
        assertThat(allowedFrom(AWAITING_PAYMENT)).containsExactly(PAID);
        assertThat(allowedFrom(PAID)).containsExactly(FUNDED);
        assertThat(allowedFrom(REFUSED)).isEmpty();
        assertThat(allowedFrom(FUNDED)).isEmpty();
    }

    @Test
    void refusedAndFundedAreFinal() {
        assertThat(EnumSet.allOf(TopUpState.class).stream().filter(TopUpState::isFinal))
                .containsExactlyInAnyOrder(REFUSED, FUNDED);
    }

    @Test
    void neverMovesBackOrSkipsAStep() {
        assertThat(PAID.canMoveTo(AWAITING_PAYMENT)).isFalse();
        assertThat(CREATED.canMoveTo(PAID)).isFalse();
        assertThat(AWAITING_PAYMENT.canMoveTo(FUNDED)).isFalse();
        assertThat(CREATED.canMoveTo(CREATED)).isFalse();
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
