package io.github.technoflask.flowpay.wallet.wallet.domain;

import io.github.technoflask.flowpay.wallet.ledger.domain.Currency;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * One row of {@code limit_tier}: the four Limits every Wallet on the tier shares (S-11.9). Read
 * only; migrations change it, and a change applies to every Wallet on the tier at once.
 *
 * <p>The database's CHECKs already guard these rows, so the constructor only refuses nulls.
 *
 * @param currency the currency of the Limits, and of a Main Balance opened on this tier
 */
public record LimitTier(
        LimitTierName name,
        Currency currency,
        BigDecimal transferMaximum,
        BigDecimal outflowLimit,
        BigDecimal inflowLimit,
        BigDecimal balanceCap) {

    public LimitTier {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(transferMaximum, "transferMaximum");
        Objects.requireNonNull(outflowLimit, "outflowLimit");
        Objects.requireNonNull(inflowLimit, "inflowLimit");
        Objects.requireNonNull(balanceCap, "balanceCap");
    }
}
