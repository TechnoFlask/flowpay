package io.github.technoflask.flowpay.wallet.limit.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.LimitTier.LIMIT_TIER;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.LimitTierRecord;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * Reads {@code limit_tier}. wallet_app can only read it: migrations write it. The Limit Window
 * arrives as a {@code Duration}: the generated column's converter refuses a window in months.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LimitTierRepository {

    private final DSLContext dsl;

    public Optional<LimitTier> find(LimitTierName name) {
        return dsl.selectFrom(LIMIT_TIER)
                .where(LIMIT_TIER.TIER.eq(name))
                .fetchOptional(LimitTierRepository::tier);
    }

    private static LimitTier tier(LimitTierRecord row) {
        Currency currency = row.getCurrency();
        return new LimitTier(
                row.getTier(),
                currency,
                new Money(row.getTransferMaximum(), currency),
                new Money(row.getOutflowLimit(), currency),
                new Money(row.getInflowLimit(), currency),
                new Money(row.getBalanceCap(), currency),
                new Money(row.getFundingMaximum(), currency),
                new Money(row.getFundingLimit(), currency),
                row.getLimitWindow());
    }
}
