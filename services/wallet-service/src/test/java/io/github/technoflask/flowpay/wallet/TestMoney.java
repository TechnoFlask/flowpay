package io.github.technoflask.flowpay.wallet;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;

/** Amounts in tests: everything in M2 is INR. */
public final class TestMoney {

    private TestMoney() {}

    public static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
