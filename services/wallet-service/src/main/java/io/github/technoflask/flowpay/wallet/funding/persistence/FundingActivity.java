package io.github.technoflask.flowpay.wallet.funding.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.activity.persistence.ActivityPaging;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.jspecify.annotations.Nullable;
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
    public List<ActivityItem> page(UUID walletId, @Nullable ActivityPosition before, int limit) {
        return dsl.select(
                        FUNDING.ID,
                        FUNDING.AMOUNT,
                        FUNDING.CURRENCY,
                        FUNDING.STATUS,
                        FUNDING.DECLINE_REASON,
                        FUNDING.CREATED_AT)
                .from(FUNDING)
                .where(FUNDING.WALLET_ID.eq(walletId))
                .and(ActivityPaging.olderThan(FUNDING.CREATED_AT, FUNDING.ID, before))
                .orderBy(ActivityPaging.newestFirst(FUNDING.CREATED_AT, FUNDING.ID))
                .limit(limit)
                .fetch(FundingActivity::item);
    }

    private static ActivityItem item(Record row) {
        String reason = row.get(FUNDING.DECLINE_REASON);
        return ActivityItem.funding(
                row.get(FUNDING.ID),
                new Money(row.get(FUNDING.AMOUNT), Currency.valueOf(row.get(FUNDING.CURRENCY))),
                status(FundingStatus.valueOf(row.get(FUNDING.STATUS))),
                reason == null ? null : FundingDeclineReason.valueOf(reason).name(),
                row.get(FUNDING.CREATED_AT).toInstant());
    }

    /** Through Funding's own enum, so a new status fails to compile here, not at runtime. */
    private static ActivityItem.Status status(FundingStatus status) {
        return switch (status) {
            case COMPLETED -> ActivityItem.Status.COMPLETED;
            case DECLINED -> ActivityItem.Status.DECLINED;
        };
    }
}
