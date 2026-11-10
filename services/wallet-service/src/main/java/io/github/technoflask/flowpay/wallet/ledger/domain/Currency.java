package io.github.technoflask.flowpay.wallet.ledger.domain;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * A currency FlowPay holds, with its minor-unit scale. Same list as the schema's {@code
 * ck_*_currency} CHECKs and the same scale as its {@code ck_*_scale} CHECKs: adding one changes
 * both.
 */
public enum Currency {
    INR(2);

    private final int scale;

    Currency(int scale) {
        this.scale = scale;
    }

    /** Digits after the decimal point: 2 for paise. */
    public int scale() {
        return scale;
    }

    /** Whether the amount has no more decimals than this currency allows. */
    public boolean fits(BigDecimal amount) {
        Objects.requireNonNull(amount, "amount");
        return amount.stripTrailingZeros().scale() <= scale;
    }
}
