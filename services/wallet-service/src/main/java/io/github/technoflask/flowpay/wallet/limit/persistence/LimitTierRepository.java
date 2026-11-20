package io.github.technoflask.flowpay.wallet.limit.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.LimitTier.LIMIT_TIER;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.LimitTierRecord;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTierName;
import java.time.Duration;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.types.YearToSecond;
import org.springframework.stereotype.Repository;

/** Reads {@code limit_tier}. wallet_app can only read it: migrations write it. */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LimitTierRepository {

    private final DSLContext dsl;

    public Optional<LimitTier> find(LimitTierName name) {
        return dsl.selectFrom(LIMIT_TIER)
                .where(LIMIT_TIER.TIER.eq(name.value()))
                .fetchOptional(LimitTierRepository::tier);
    }

    /**
     * The tier by name, for a name that must exist: a Wallet's (guaranteed by {@code
     * fk_wallet_limit_tier}) or the one provisioning picks.
     *
     * @throws IllegalStateException if there is none: a bug, or a tier whose migration is missing
     */
    public LimitTier get(LimitTierName name) {
        return find(name).orElseThrow(() -> new IllegalStateException("No Limit Tier " + name));
    }

    private static LimitTier tier(LimitTierRecord row) {
        Currency currency = Currency.valueOf(row.getCurrency());
        return new LimitTier(
                new LimitTierName(row.getTier()),
                currency,
                new Money(row.getTransferMaximum(), currency),
                new Money(row.getOutflowLimit(), currency),
                new Money(row.getInflowLimit(), currency),
                new Money(row.getBalanceCap(), currency),
                new Money(row.getFundingMaximum(), currency),
                new Money(row.getFundingLimit(), currency),
                window(row.getLimitWindow()));
    }

    /**
     * The {@code interval} as an exact {@link Duration}. A month has no fixed length, so a window
     * written in months or years is refused rather than approximated: write it in days or hours.
     */
    static Duration window(YearToSecond interval) {
        if (interval.getYearToMonth().intValue() != 0) {
            throw new IllegalStateException(
                    "A Limit Window is days, hours or less, not months: " + interval);
        }
        return interval.getDayToSecond().toDuration();
    }
}
