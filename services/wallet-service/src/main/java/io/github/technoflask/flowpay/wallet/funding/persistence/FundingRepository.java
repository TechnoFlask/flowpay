package io.github.technoflask.flowpay.wallet.funding.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;

import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * Writes {@code funding}. Insert-only: a decided Funding never changes ({@code wallet_app} has no
 * UPDATE on it). Activity reads it through {@link FundingActivityQuery}.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FundingRepository {

    private final DSLContext dsl;

    public void insert(Funding funding) {
        dsl.insertInto(FUNDING)
                .set(FUNDING.ID, funding.id())
                .set(FUNDING.WALLET_ID, funding.walletId())
                .set(FUNDING.AMOUNT, funding.amount().amount())
                .set(FUNDING.CURRENCY, funding.amount().currency().name())
                .set(FUNDING.STATUS, funding.status().name())
                .set(
                        FUNDING.DECLINE_REASON,
                        funding.declineReason() == null ? null : funding.declineReason().name())
                .set(
                        FUNDING.LIMIT_VALUE,
                        funding.limitValue() == null ? null : funding.limitValue().amount())
                .set(FUNDING.JOURNAL_ENTRY_ID, funding.journalEntryId())
                .set(FUNDING.CREATED_AT, Timestamps.toColumn(funding.createdAt()))
                // Interim until #50's step 2: today every Funding is decided when it is inserted.
                .set(FUNDING.SETTLED_AT, Timestamps.toColumn(funding.createdAt()))
                .execute();
    }
}
