package io.github.technoflask.flowpay.wallet.limit.domain;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * One row of {@code limit_tier}: the four Limits every Wallet on the tier shares, and the rolling
 * Limit Window the Outflow and Inflow Limits are measured over. Read only; migrations change it,
 * and a change applies to every Wallet on the tier at once.
 *
 * <p>The database's CHECKs already guard these rows, so the constructor only refuses nulls and a
 * Limit in another currency than the tier's.
 *
 * @param currency the currency of the Limits, and of a Main Balance opened on this tier
 * @param limitWindow how far back from now the Outflow and Inflow Limits look; positive
 */
public record LimitTier(
        LimitTierName name,
        Currency currency,
        Money transferMaximum,
        Money outflowLimit,
        Money inflowLimit,
        Money balanceCap,
        Duration limitWindow) {

    public LimitTier {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(limitWindow, "limitWindow");
        requireInCurrency(transferMaximum, "transferMaximum", currency);
        requireInCurrency(outflowLimit, "outflowLimit", currency);
        requireInCurrency(inflowLimit, "inflowLimit", currency);
        requireInCurrency(balanceCap, "balanceCap", currency);
    }

    private static void requireInCurrency(Money limit, String name, Currency currency) {
        Objects.requireNonNull(limit, name);
        if (limit.currency() != currency) {
            throw new IllegalArgumentException(name + " is not in the tier's currency " + currency);
        }
    }

    /**
     * The first instant outside the Limit Window that ends at {@code now}: a Transfer counts while
     * its time is after this one.
     */
    public Instant windowStart(Instant now) {
        return now.minus(limitWindow);
    }

    /**
     * Whether moving {@code amount} on top of {@code soFar} would go over the {@code limit}.
     * Reaching a Limit exactly is allowed; only exceeding it is not. Compared by value, never with
     * {@code equals}, which also compares the scale.
     */
    public static boolean wouldExceed(Money soFar, Money amount, Money limit) {
        return soFar.plus(amount).compareTo(limit) > 0;
    }
}
