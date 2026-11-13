package io.github.technoflask.flowpay.wallet.funding.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * A Wallet's Fundings, Completed and Declined, for its Activity, served by {@code
 * ix_funding_wallet}. Funding is the Customer's own money coming in, so its decline reason is
 * theirs to see as recorded.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FundingActivity implements ActivitySource {

    private final DSLContext dsl;

    @Override
    public List<ActivityItem> page(UUID walletId, ActivityPosition before, int limit) {
        return dsl.select(
                        FUNDING.ID,
                        FUNDING.AMOUNT,
                        FUNDING.CURRENCY,
                        FUNDING.STATUS,
                        FUNDING.DECLINE_REASON,
                        FUNDING.CREATED_AT)
                .from(FUNDING)
                .where(FUNDING.WALLET_ID.eq(walletId))
                .and(olderThan(before))
                .orderBy(FUNDING.CREATED_AT.desc(), FUNDING.ID.desc())
                .limit(limit)
                .fetch(FundingActivity::item);
    }

    /** One row comparison, so {@code ix_funding_wallet (wallet_id, created_at, id)} serves it. */
    private static Condition olderThan(ActivityPosition before) {
        return before == null
                ? DSL.noCondition()
                : DSL.row(FUNDING.CREATED_AT, FUNDING.ID)
                        .lt(Timestamps.toColumn(before.occurredAt()), before.id());
    }

    private static ActivityItem item(Record row) {
        return new ActivityItem(
                row.get(FUNDING.ID),
                ActivityItem.Kind.FUNDING,
                ActivityItem.Direction.IN,
                new Money(row.get(FUNDING.AMOUNT), Currency.valueOf(row.get(FUNDING.CURRENCY))),
                ActivityItem.Status.valueOf(row.get(FUNDING.STATUS)),
                row.get(FUNDING.DECLINE_REASON),
                null,
                row.get(FUNDING.CREATED_AT).toInstant());
    }
}
