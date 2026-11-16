package io.github.technoflask.flowpay.wallet.wallet.domain;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The name of a Limit Tier, e.g. {@code REGULAR}. A value, not an enum: tiers are rows of {@code
 * limit_tier}, added by migrations, so a new tier needs no code change.
 */
public record LimitTierName(String value) {

    /** Same rule as {@code ck_limit_tier_name}. Declared first: {@link #REGULAR} needs it. */
    static final Pattern FORMAT = Pattern.compile("^[A-Z][A-Z_]{1,31}$");

    /** Every Wallet's tier in M2 (S-11.9). */
    public static final LimitTierName REGULAR = new LimitTierName("REGULAR");

    public LimitTierName {
        Objects.requireNonNull(value, "value");
        if (!FORMAT.matcher(value).matches()) {
            throw new IllegalArgumentException("Not a Limit Tier name: " + value);
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
