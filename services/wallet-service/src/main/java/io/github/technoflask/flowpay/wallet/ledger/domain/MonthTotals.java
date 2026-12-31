package io.github.technoflask.flowpay.wallet.ledger.domain;

import io.github.technoflask.flowpay.money.Money;
import java.time.YearMonth;
import java.util.Objects;

/**
 * What moved in and out of a Main Balance in one month. Added together, the {@link #net()} of every
 * month is the balance: both come from the same Postings.
 *
 * @param in the sum of what was added, never negative
 * @param out the sum of what was taken, never negative either
 */
public record MonthTotals(YearMonth month, Money in, Money out) {

    public MonthTotals {
        Objects.requireNonNull(month, "month");
        Objects.requireNonNull(in, "in");
        Objects.requireNonNull(out, "out");
        if (in.isNegative() || out.isNegative()) {
            throw new IllegalArgumentException("In and out are sums without a sign");
        }
    }

    /** Negative when more went out than came in. */
    public Money net() {
        return in.minus(out);
    }
}
