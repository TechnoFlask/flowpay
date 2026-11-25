package io.github.technoflask.flowpay.payment.topup.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TopUpTest {

    private static final Instant NOW = Instant.parse("2026-11-20T10:00:00Z");

    @Test
    void aNewTopUpIsCreatedWithNothingElseYet() {
        TopUp topUp = create("100");

        assertThat(topUp.state()).isEqualTo(TopUpState.CREATED);
        assertThat(topUp.walletDeclineReason()).isNull();
        assertThat(topUp.refundId()).isNull();
        assertThat(topUp.paymentIntentId()).isNull();
        assertThat(topUp.createdAt()).isEqualTo(NOW);
    }

    /** ₹100 is allowed; a paisa less is not (S-16.16). */
    @Test
    void refusesLessThanTheMinimum() {
        assertThat(create("100.00").amount()).isEqualTo(TopUp.minimumFor(Currency.INR));
        assertThatThrownBy(() -> create("99.99"))
                .isInstanceOfSatisfying(
                        TopUp.BelowMinimumException.class,
                        e -> assertThat(e.minimum()).isEqualTo(inr("100")));
    }

    @Test
    void aRepeatIsTheSameRequestOnlyForTheSameAmount() {
        TopUp topUp = create("500");

        assertThat(topUp.isSameRequestAs(inr("500.00"))).isTrue();
        assertThat(topUp.isSameRequestAs(inr("500.01"))).isFalse();
    }

    private static TopUp create(String amount) {
        return TopUp.create(UUID.randomUUID(), UUID.randomUUID(), "key-1", inr(amount), NOW);
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
