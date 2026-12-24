package io.github.technoflask.flowpay.reporting.shared;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * What a read of the projections gives back: the sum of some rows' amounts in one currency, and how
 * many rows there were. Sums in different currencies are never added together, so a read gives one
 * of these per currency, and none for a currency with no rows: a zero would need a currency nothing
 * reported.
 *
 * @param sum the rows' amounts added up, positive since every amount is
 * @param count how many rows, at least one
 */
public record CurrencyTotal(String currency, BigDecimal sum, long count) {

    public CurrencyTotal {
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(sum, "sum");
        if (sum.signum() <= 0) {
            throw new IllegalArgumentException("A total of positive amounts is positive: " + sum);
        }
        if (count < 1) {
            throw new IllegalArgumentException("A total is of at least one row");
        }
    }
}
