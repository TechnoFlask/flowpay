package io.github.technoflask.flowpay.wallet.persistence;

import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import org.jooq.impl.AbstractConverter;
import org.jspecify.annotations.Nullable;

/**
 * A Limit Tier name column ({@code limit_tier.tier}, {@code wallet.limit_tier}) as a {@link
 * LimitTierName}. The jOOQ code generator applies it, so repositories never wrap the text
 * themselves. Not an enum converter: tiers are rows, added by migrations.
 */
public final class LimitTierNameConverter extends AbstractConverter<String, LimitTierName> {

    public LimitTierNameConverter() {
        super(String.class, LimitTierName.class);
    }

    @Override
    public @Nullable LimitTierName from(@Nullable String name) {
        return name == null ? null : new LimitTierName(name);
    }

    @Override
    public @Nullable String to(@Nullable LimitTierName name) {
        return name == null ? null : name.value();
    }
}
