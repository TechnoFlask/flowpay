package io.github.technoflask.flowpay.wallet.funding.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.persistence.ActivityPaging;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * One page of a Wallet's Fundings, Completed and Declined, newest first, served by {@code
 * ix_funding_wallet}. Returns them as stored; the use case decides how Activity shows them.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FundingActivityQuery {

    private final DSLContext dsl;

    public List<Funding> page(UUID walletId, @Nullable ActivityPosition before, int limit) {
        return dsl.selectFrom(FUNDING)
                .where(FUNDING.WALLET_ID.eq(walletId))
                .and(ActivityPaging.olderThan(FUNDING.CREATED_AT, FUNDING.ID, before))
                .orderBy(ActivityPaging.newestFirst(FUNDING.CREATED_AT, FUNDING.ID))
                .limit(limit)
                .fetch(FundingActivityQuery::funding);
    }

    private static Funding funding(Record row) {
        Currency currency = Currency.valueOf(row.get(FUNDING.CURRENCY));
        String reason = row.get(FUNDING.DECLINE_REASON);
        BigDecimal limitValue = row.get(FUNDING.LIMIT_VALUE);
        return new Funding(
                row.get(FUNDING.ID),
                row.get(FUNDING.WALLET_ID),
                new Money(row.get(FUNDING.AMOUNT), currency),
                FundingStatus.valueOf(row.get(FUNDING.STATUS)),
                reason == null ? null : FundingDeclineReason.valueOf(reason),
                limitValue == null ? null : new Money(limitValue, currency),
                row.get(FUNDING.JOURNAL_ENTRY_ID),
                row.get(FUNDING.CREATED_AT).toInstant());
    }
}
