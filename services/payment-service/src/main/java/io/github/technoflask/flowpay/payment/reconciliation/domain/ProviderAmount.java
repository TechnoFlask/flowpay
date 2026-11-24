package io.github.technoflask.flowpay.payment.reconciliation.domain;

import io.github.technoflask.flowpay.money.Money;
import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;

/**
 * An amount as the provider reports it: minor units in the object's own currency, which may be one
 * FlowPay doesn't hold. The charge's own amount and currency, never the balance line's settlement
 * figures, so exchange rates can't look like mismatches (S-24.5).
 *
 * @param currency the provider's lowercase ISO code ({@code inr})
 */
public record ProviderAmount(long minorUnits, String currency) {

    public ProviderAmount {
        Objects.requireNonNull(currency, "currency");
    }

    /** The same currency and, in its minor units, the same amount. */
    public boolean matches(Money ours) {
        return currency.equals(ours.currency().name().toLowerCase(Locale.ROOT))
                && ours.amount()
                                .movePointRight(ours.currency().scale())
                                .compareTo(BigDecimal.valueOf(minorUnits))
                        == 0;
    }

    @Override
    public String toString() {
        return minorUnits + " " + currency + " (minor units)";
    }
}
