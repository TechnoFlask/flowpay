package io.github.technoflask.flowpay.wallet.ledger.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.JournalEntry.JOURNAL_ENTRY;
import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Posting.POSTING;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.domain.MonthTotals;
import io.github.technoflask.flowpay.wallet.shared.Months;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Adds up a Main Balance's Postings by month. It reads the Wallet's whole history each time, found
 * by {@code ix_posting_ledger_account}: fine at this size. A finished month never changes, so
 * storing its totals is the next step if a history grows long.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class MonthTotalsQuery {

    private final DSLContext dsl;

    /** Newest first. A month in which nothing moved is left out. */
    public List<MonthTotals> ofMainBalance(UUID walletId) {
        Field<Instant> monthStart =
                DSL.field(
                        "date_trunc('month', {0}, {1})",
                        JOURNAL_ENTRY.POSTED_AT.getDataType(),
                        JOURNAL_ENTRY.POSTED_AT,
                        DSL.inline(Months.ZONE.getId()));
        Field<BigDecimal> in = sumWhere(POSTING.AMOUNT, POSTING.AMOUNT.gt(BigDecimal.ZERO));
        Field<BigDecimal> out = sumWhere(POSTING.AMOUNT.neg(), POSTING.AMOUNT.lt(BigDecimal.ZERO));
        return dsl.select(monthStart, in, out, POSTING.CURRENCY)
                .from(LEDGER_ACCOUNT)
                .join(POSTING)
                .on(POSTING.LEDGER_ACCOUNT_ID.eq(LEDGER_ACCOUNT.ID))
                .join(JOURNAL_ENTRY)
                .on(JOURNAL_ENTRY.ID.eq(POSTING.JOURNAL_ENTRY_ID))
                .where(LEDGER_ACCOUNT.WALLET_ID.eq(walletId))
                .and(LEDGER_ACCOUNT.KIND.eq(LedgerAccountKind.MAIN_BALANCE))
                .groupBy(monthStart, POSTING.CURRENCY)
                .orderBy(monthStart.desc())
                .fetch(
                        row ->
                                new MonthTotals(
                                        YearMonth.from(row.value1().atZone(Months.ZONE)),
                                        new Money(row.value2(), row.value4()),
                                        new Money(row.value3(), row.value4())));
    }

    private static Field<BigDecimal> sumWhere(Field<BigDecimal> amount, Condition condition) {
        return DSL.coalesce(DSL.sum(amount).filterWhere(condition), BigDecimal.ZERO);
    }
}
