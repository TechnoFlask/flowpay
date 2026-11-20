package io.github.technoflask.flowpay.wallet.funding.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.persistence.ActivityPaging;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * One page of a Wallet's Fundings, Completed and Declined, newest first, served by {@code
 * ix_funding_wallet}. Returns them as stored; the use case decides how Activity shows them. (#50
 * step 7 adds Pending, and Cancelled on request.)
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FundingActivityQuery {

    private final DSLContext dsl;

    public List<Funding> page(UUID walletId, @Nullable ActivityPosition before, int limit) {
        return dsl.selectFrom(FUNDING)
                .where(FUNDING.WALLET_ID.eq(walletId))
                .and(
                        FUNDING.STATUS.in(
                                FundingStatus.COMPLETED.name(), FundingStatus.DECLINED.name()))
                .and(ActivityPaging.olderThan(FUNDING.CREATED_AT, FUNDING.ID, before))
                .orderBy(ActivityPaging.newestFirst(FUNDING.CREATED_AT, FUNDING.ID))
                .limit(limit)
                .fetch(FundingRows::funding);
    }
}
