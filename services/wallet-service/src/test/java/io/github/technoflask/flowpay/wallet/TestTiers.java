package io.github.technoflask.flowpay.wallet;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import java.time.Duration;

/** Limit Tiers for tests that need no database. */
public final class TestTiers {

    private TestTiers() {}

    /**
     * Small numbers that read easily: Transfer Maximum 50, Outflow 100, Inflow 200, Balance Cap
     * 300, Funding Maximum 150, Funding Limit 250, over 24 hours.
     */
    public static LimitTier small() {
        return new LimitTier(
                LimitTierName.REGULAR,
                Currency.INR,
                inr("50"),
                inr("100"),
                inr("200"),
                inr("300"),
                inr("150"),
                inr("250"),
                Duration.ofHours(24));
    }
}
