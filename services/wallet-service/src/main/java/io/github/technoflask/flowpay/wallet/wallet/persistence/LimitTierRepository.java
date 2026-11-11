package io.github.technoflask.flowpay.wallet.wallet.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.LimitTier.LIMIT_TIER;

import io.github.technoflask.flowpay.wallet.ledger.domain.Currency;
import io.github.technoflask.flowpay.wallet.wallet.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.wallet.domain.LimitTierName;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Reads {@code limit_tier}. wallet_app can only read it: migrations write it (S-11.9). */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LimitTierRepository {

    private final DSLContext dsl;

    public Optional<LimitTier> find(LimitTierName name) {
        return dsl.selectFrom(LIMIT_TIER)
                .where(LIMIT_TIER.TIER.eq(name.value()))
                .fetchOptional(
                        row ->
                                new LimitTier(
                                        new LimitTierName(row.getTier()),
                                        Currency.valueOf(row.getCurrency()),
                                        row.getTransferMaximum(),
                                        row.getOutflowLimit(),
                                        row.getInflowLimit(),
                                        row.getBalanceCap()));
    }
}
