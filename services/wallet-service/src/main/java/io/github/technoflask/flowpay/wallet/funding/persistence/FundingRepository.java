package io.github.technoflask.flowpay.wallet.funding.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes {@code funding}. Facts only: which Funding exists, what it holds, what the sums
 * are. The use cases decide what a status or a sum means.
 *
 * <p>A Funding is written twice at most: inserted (Pending, or Declined at opening), then settled
 * once out of Pending. {@code wallet_app} may update only the outcome columns. Activity reads it
 * through {@link FundingActivityQuery}.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FundingRepository {

    private static final Condition PENDING = FUNDING.STATUS.eq(FundingStatus.PENDING.name());

    private final DSLContext dsl;

    public void insert(Funding funding) {
        dsl.insertInto(FUNDING)
                .set(FUNDING.ID, funding.id())
                .set(FUNDING.WALLET_ID, funding.walletId())
                .set(FUNDING.AMOUNT, funding.amount().amount())
                .set(FUNDING.CURRENCY, funding.amount().currency().name())
                .set(FUNDING.CREATED_AT, Timestamps.toColumn(funding.createdAt()))
                .set(FUNDING.STATUS, funding.status().name())
                .set(FUNDING.DECLINE_REASON, declineReason(funding))
                .set(FUNDING.LIMIT_VALUE, limitValue(funding))
                .set(FUNDING.JOURNAL_ENTRY_ID, funding.journalEntryId())
                .set(FUNDING.SETTLED_AT, settledAt(funding))
                .execute();
    }

    /** The Funding with this id (a top-up id), as committed; no lock. */
    public Optional<Funding> find(UUID id) {
        return dsl.selectFrom(FUNDING).where(FUNDING.ID.eq(id)).fetchOptional(FundingRows::funding);
    }

    /**
     * The Funding with this id, row-locked ({@code FOR UPDATE}) until the transaction ends. Under
     * READ COMMITTED the row is read after the lock is granted, so it is never older than the last
     * committed settle. Lock order everywhere: the Funding row first, then Ledger Accounts.
     */
    public Optional<Funding> lock(UUID id) {
        return dsl.selectFrom(FUNDING)
                .where(FUNDING.ID.eq(id))
                .forUpdate()
                .fetchOptional(FundingRows::funding);
    }

    /**
     * Writes the outcome of a Funding that has just left Pending, guarded by {@code status =
     * 'PENDING'} in the database too.
     *
     * @return false if the stored row was no longer Pending (or missing), so nothing was written
     */
    public boolean settle(Funding settled) {
        if (settled.isPending()) {
            throw new IllegalArgumentException("Funding " + settled.id() + " is still Pending");
        }
        int updated =
                dsl.update(FUNDING)
                        .set(FUNDING.STATUS, settled.status().name())
                        .set(FUNDING.DECLINE_REASON, declineReason(settled))
                        .set(FUNDING.LIMIT_VALUE, limitValue(settled))
                        .set(FUNDING.JOURNAL_ENTRY_ID, settled.journalEntryId())
                        .set(FUNDING.SETTLED_AT, settledAt(settled))
                        .where(FUNDING.ID.eq(settled.id()))
                        .and(PENDING)
                        .execute();
        return updated == 1;
    }

    /**
     * The sum of the Wallet's Pending and Completed Fundings created after {@code since}: what
     * counts towards the Funding Limit. Pending ones are reservations, so they count until they
     * settle. Served by {@code ix_funding_wallet}. Safe to decide on only under the lock Open
     * Funding takes (S-18.2).
     */
    public Money pendingOrCompletedSince(UUID walletId, Instant since, Currency currency) {
        return sum(
                FUNDING.WALLET_ID
                        .eq(walletId)
                        .and(
                                FUNDING.STATUS.in(
                                        FundingStatus.PENDING.name(),
                                        FundingStatus.COMPLETED.name()))
                        .and(FUNDING.CREATED_AT.gt(Timestamps.toColumn(since))),
                currency);
    }

    /**
     * The sum of the Wallet's Pending Fundings, of any age: the money already promised to the
     * Wallet, which the Balance Cap check adds to what it holds.
     */
    public Money pendingTotal(UUID walletId, Currency currency) {
        return sum(FUNDING.WALLET_ID.eq(walletId).and(PENDING), currency);
    }

    /** All of a Wallet's Fundings are in its tier's currency, so no currency filter. */
    private Money sum(Condition condition, Currency currency) {
        BigDecimal sum =
                dsl.select(DSL.coalesce(DSL.sum(FUNDING.AMOUNT), BigDecimal.ZERO))
                        .from(FUNDING)
                        .where(condition)
                        .fetchSingle()
                        .value1();
        return new Money(Objects.requireNonNull(sum), currency);
    }

    private static @Nullable String declineReason(Funding funding) {
        FundingDeclineReason reason = funding.declineReason();
        return reason == null ? null : reason.name();
    }

    private static @Nullable BigDecimal limitValue(Funding funding) {
        Money limitValue = funding.limitValue();
        return limitValue == null ? null : limitValue.amount();
    }

    private static @Nullable OffsetDateTime settledAt(Funding funding) {
        Instant settledAt = funding.settledAt();
        return settledAt == null ? null : Timestamps.toColumn(settledAt);
    }
}
