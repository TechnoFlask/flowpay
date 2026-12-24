package io.github.technoflask.flowpay.wallet.ledger.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;
import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerDiscrepancy.LEDGER_DISCREPANCY;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Posting.POSTING;

import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerDiscrepancyKind;
import java.math.BigDecimal;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

/**
 * Finds what the ledger's stored numbers disagree on and records it in {@code ledger_discrepancy}.
 *
 * <p>Each check is one {@code INSERT … SELECT}: one statement reads one snapshot, so a Transfer
 * that commits halfway through is either all in it or not at all (its balance update and its
 * Postings commit together). {@code ON CONFLICT DO NOTHING} on {@code uq_ledger_discrepancy_open}
 * keeps one open row per subject, however often a check finds it again, and makes two replicas
 * running the same check at once harmless.
 *
 * <p>Each scans every account or Posting: fine at this size, and an index on {@code posting
 * (ledger_account_id)} serves the per-account sums.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class LedgerDiscrepancyRepository {

    private final DSLContext dsl;

    /**
     * Records each Ledger Account whose balance differs from the sum of its Postings: expected the
     * sum, actual the balance.
     *
     * @return how many new open discrepancies were recorded
     */
    public int recordAccountBalanceMismatches(Instant detectedAt) {
        Field<BigDecimal> postings = DSL.coalesce(DSL.sum(POSTING.AMOUNT), BigDecimal.ZERO);
        return dsl.insertInto(
                        LEDGER_DISCREPANCY,
                        LEDGER_DISCREPANCY.KIND,
                        LEDGER_DISCREPANCY.LEDGER_ACCOUNT_ID,
                        LEDGER_DISCREPANCY.EXPECTED,
                        LEDGER_DISCREPANCY.ACTUAL,
                        LEDGER_DISCREPANCY.DETECTED_AT)
                .select(
                        dsl.select(
                                        kind(LedgerDiscrepancyKind.ACCOUNT_BALANCE),
                                        LEDGER_ACCOUNT.ID,
                                        postings,
                                        LEDGER_ACCOUNT.BALANCE,
                                        detected(detectedAt))
                                .from(LEDGER_ACCOUNT)
                                .leftJoin(POSTING)
                                .on(POSTING.LEDGER_ACCOUNT_ID.eq(LEDGER_ACCOUNT.ID))
                                .groupBy(LEDGER_ACCOUNT.ID)
                                .having(LEDGER_ACCOUNT.BALANCE.ne(postings)))
                .onConflictDoNothing()
                .execute();
    }

    /**
     * Records each Journal Entry whose Postings don't sum to zero: expected zero, actual the sum.
     * The deferred trigger refuses such an entry at commit, so this is the audit behind it.
     *
     * @return how many new open discrepancies were recorded
     */
    public int recordUnbalancedJournalEntries(Instant detectedAt) {
        Field<BigDecimal> sum = DSL.sum(POSTING.AMOUNT);
        return dsl.insertInto(
                        LEDGER_DISCREPANCY,
                        LEDGER_DISCREPANCY.KIND,
                        LEDGER_DISCREPANCY.JOURNAL_ENTRY_ID,
                        LEDGER_DISCREPANCY.EXPECTED,
                        LEDGER_DISCREPANCY.ACTUAL,
                        LEDGER_DISCREPANCY.DETECTED_AT)
                .select(
                        dsl.select(
                                        kind(LedgerDiscrepancyKind.JOURNAL_ENTRY_UNBALANCED),
                                        POSTING.JOURNAL_ENTRY_ID,
                                        DSL.inline(BigDecimal.ZERO),
                                        sum,
                                        detected(detectedAt))
                                .from(POSTING)
                                .groupBy(POSTING.JOURNAL_ENTRY_ID)
                                .having(sum.ne(BigDecimal.ZERO)))
                .onConflictDoNothing()
                .execute();
    }

    /**
     * Records a ledger whose balances of one currency don't sum to zero: expected zero, actual the
     * sum. Every entry moves money between accounts, so together they always net to nothing.
     *
     * @return how many new open discrepancies were recorded; at most one is ever open
     */
    public int recordLedgerNotZero(Instant detectedAt) {
        Field<BigDecimal> sum = DSL.sum(LEDGER_ACCOUNT.BALANCE);
        return dsl.insertInto(
                        LEDGER_DISCREPANCY,
                        LEDGER_DISCREPANCY.KIND,
                        LEDGER_DISCREPANCY.EXPECTED,
                        LEDGER_DISCREPANCY.ACTUAL,
                        LEDGER_DISCREPANCY.DETECTED_AT)
                .select(
                        dsl.select(
                                        kind(LedgerDiscrepancyKind.LEDGER_NOT_ZERO),
                                        DSL.inline(BigDecimal.ZERO),
                                        sum,
                                        detected(detectedAt))
                                .from(LEDGER_ACCOUNT)
                                .groupBy(LEDGER_ACCOUNT.CURRENCY)
                                .having(sum.ne(BigDecimal.ZERO)))
                .onConflictDoNothing()
                .execute();
    }

    /** How many discrepancies of this kind no human has resolved yet. */
    public int countOpen(LedgerDiscrepancyKind kind) {
        return dsl.fetchCount(
                LEDGER_DISCREPANCY,
                LEDGER_DISCREPANCY.KIND.eq(kind).and(LEDGER_DISCREPANCY.RESOLVED_AT.isNull()));
    }

    private static Field<LedgerDiscrepancyKind> kind(LedgerDiscrepancyKind kind) {
        return DSL.inline(kind, LEDGER_DISCREPANCY.KIND);
    }

    private static Field<Instant> detected(Instant detectedAt) {
        return DSL.val(Timestamps.stored(detectedAt), LEDGER_DISCREPANCY.DETECTED_AT);
    }
}
