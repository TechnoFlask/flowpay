package io.github.technoflask.flowpay.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * An amount in a currency (ADR-0004). The amount always has exactly its currency's scale ({@code
 * 100} INR is held as {@code 100.00}), set with {@link RoundingMode#UNNECESSARY}: an amount with
 * more decimals than the currency allows is refused, never rounded. Because the scale is fixed,
 * {@code equals} is safe: {@code 100.5} and {@code 100.50} INR are the same Money.
 *
 * <p>A value object, not an entity: it has no identity, and two Moneys with the same amount and
 * currency are interchangeable. It may be negative or zero (a ledger posting's sign is its
 * direction); a rule that needs a positive amount checks it where the rule lives.
 */
public record Money(BigDecimal amount, Currency currency) implements Comparable<Money> {

    public Money {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        if (!currency.fits(amount)) {
            throw new IllegalArgumentException(
                    "A " + currency + " amount has at most " + currency.scale() + " decimals");
        }
        amount = amount.setScale(currency.scale(), RoundingMode.UNNECESSARY);
    }

    public static Money zero(Currency currency) {
        return new Money(BigDecimal.ZERO, currency);
    }

    /**
     * Parses a plain decimal string, as amounts travel in APIs and events ({@code "100.50"}).
     *
     * @throws NumberFormatException if it is not a decimal number
     * @throws IllegalArgumentException if it has more decimals than the currency allows
     */
    public static Money parse(String amount, Currency currency) {
        Objects.requireNonNull(amount, "amount");
        return new Money(new BigDecimal(amount), currency);
    }

    /**
     * @throws IllegalArgumentException if the currencies differ
     */
    public Money plus(Money other) {
        return new Money(amount.add(sameCurrency(other).amount), currency);
    }

    /**
     * @throws IllegalArgumentException if the currencies differ
     */
    public Money minus(Money other) {
        return new Money(amount.subtract(sameCurrency(other).amount), currency);
    }

    public Money negate() {
        return new Money(amount.negate(), currency);
    }

    public boolean isPositive() {
        return amount.signum() > 0;
    }

    public boolean isNegative() {
        return amount.signum() < 0;
    }

    public boolean isZero() {
        return amount.signum() == 0;
    }

    /**
     * Orders amounts of one currency.
     *
     * @throws IllegalArgumentException if the currencies differ: they have no order
     */
    @Override
    public int compareTo(Money other) {
        return amount.compareTo(sameCurrency(other).amount);
    }

    /**
     * Whether this amount is over the limit. Reaching a limit exactly is allowed.
     *
     * @throws IllegalArgumentException if the currencies differ
     */
    public boolean exceeds(Money limit) {
        return compareTo(limit) > 0;
    }

    /** The amount as APIs and events carry it: plain digits, the currency's scale, no exponent. */
    public String toPlainString() {
        return amount.toPlainString();
    }

    @Override
    public String toString() {
        return toPlainString() + " " + currency;
    }

    private Money sameCurrency(Money other) {
        Objects.requireNonNull(other, "other");
        if (other.currency != currency) {
            throw new IllegalArgumentException(
                    "Cannot combine " + currency + " with " + other.currency);
        }
        return other;
    }
}
