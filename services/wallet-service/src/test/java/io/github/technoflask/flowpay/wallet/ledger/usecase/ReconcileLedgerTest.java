package io.github.technoflask.flowpay.wallet.ledger.usecase;

import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;
import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerDiscrepancy.LEDGER_DISCREPANCY;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestLedger;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.LedgerDiscrepancyRecord;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerDiscrepancyKind;
import io.github.technoflask.flowpay.wallet.ledger.metrics.LedgerDiscrepancyMetrics;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Reconciliation against the wallet database: a balance that drifted from its Postings, or a
 * Journal Entry rewritten so it no longer sums to zero, is recorded once and counted by the metric;
 * nothing is corrected. The deferred trigger refuses an unbalanced entry when it is written, so the
 * test rewrites a stored Posting instead.
 */
@SpringBootTest
class ReconcileLedgerTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private ReconcileLedger reconcileLedger;
    @Autowired private LedgerDiscrepancyMetrics metrics;
    @Autowired private TestFundings testFundings;
    @Autowired private TestLedger ledger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;

    @Test
    void aHealthyWalletIsNeverRecorded() {
        Wallet wallet = TestWallets.provision(provision, tx);
        testFundings.topUp(wallet, "500");

        reconcileLedger.reconcile();

        assertThat(recordedFor(ledger.mainBalanceId(wallet.id()))).isEmpty();
    }

    @Test
    void aBalanceThatDriftedIsRecordedOnceAndLeftAlone() {
        Wallet wallet = TestWallets.provision(provision, tx);
        testFundings.topUp(wallet, "500");
        UUID main = ledger.mainBalanceId(wallet.id());
        drift(main);

        assertThat(reconcileLedger.reconcile()).isPositive();
        reconcileLedger.reconcile();

        List<LedgerDiscrepancyRecord> recorded = recordedFor(main);
        assertThat(recorded).hasSize(1);
        LedgerDiscrepancyRecord discrepancy = recorded.getFirst();
        assertThat(discrepancy.getKind()).isEqualTo(LedgerDiscrepancyKind.ACCOUNT_BALANCE);
        assertThat(discrepancy.getExpected()).isEqualByComparingTo("500.00");
        assertThat(discrepancy.getActual()).isEqualByComparingTo("500.01");
        assertThat(discrepancy.getResolvedAt()).isNull();
        // Never corrected: the stored balance still says what it said.
        assertThat(
                        dsl.select(LEDGER_ACCOUNT.BALANCE)
                                .from(LEDGER_ACCOUNT)
                                .where(LEDGER_ACCOUNT.ID.eq(main))
                                .fetchSingle(LEDGER_ACCOUNT.BALANCE))
                .isEqualByComparingTo("500.01");
        // The ledger as a whole no longer nets to zero either.
        assertThat(open(LedgerDiscrepancyKind.LEDGER_NOT_ZERO)).isPositive();
    }

    @Test
    void aJournalEntryThatNoLongerSumsToZeroIsRecordedOnce() throws SQLException {
        Wallet wallet = TestWallets.provision(provision, tx);
        Funding funding = testFundings.topUp(wallet, "500");
        UUID entry = Objects.requireNonNull(funding.journalEntryId());
        UUID main = ledger.mainBalanceId(wallet.id());
        unbalance(entry, main);

        reconcileLedger.reconcile();
        reconcileLedger.reconcile();

        List<LedgerDiscrepancyRecord> recorded =
                dsl.selectFrom(LEDGER_DISCREPANCY)
                        .where(LEDGER_DISCREPANCY.JOURNAL_ENTRY_ID.eq(entry))
                        .fetch();
        assertThat(recorded).hasSize(1);
        assertThat(recorded.getFirst().getKind())
                .isEqualTo(LedgerDiscrepancyKind.JOURNAL_ENTRY_UNBALANCED);
        assertThat(recorded.getFirst().getExpected()).isEqualByComparingTo("0");
        assertThat(recorded.getFirst().getActual()).isEqualByComparingTo("0.01");
    }

    @Test
    void theMetricCountsOpenDiscrepanciesByKind() {
        Wallet wallet = TestWallets.provision(provision, tx);
        testFundings.topUp(wallet, "500");
        drift(ledger.mainBalanceId(wallet.id()));
        reconcileLedger.reconcile();
        SimpleMeterRegistry registry = new SimpleMeterRegistry();

        metrics.bindTo(registry);

        assertThat(
                        registry.get("flowpay.ledger.discrepancies.open")
                                .tag("kind", "ACCOUNT_BALANCE")
                                .gauge()
                                .value())
                .isEqualTo(open(LedgerDiscrepancyKind.ACCOUNT_BALANCE))
                .isPositive();
        assertThat(registry.get("flowpay.ledger.discrepancies.open").gauges()).hasSize(3);
    }

    /** What a bug writing the balance without its Posting would leave behind. */
    private void drift(UUID accountId) {
        dsl.update(LEDGER_ACCOUNT)
                .set(LEDGER_ACCOUNT.BALANCE, LEDGER_ACCOUNT.BALANCE.plus(new BigDecimal("0.01")))
                .where(LEDGER_ACCOUNT.ID.eq(accountId))
                .execute();
    }

    /**
     * What a bug rewriting a stored Posting would leave behind. The balance trigger checks only
     * inserts, and the app role may not update a Posting at all, so this runs as the owner.
     */
    private static void unbalance(UUID journalEntryId, UUID accountId) throws SQLException {
        try (Connection owner =
                        DriverManager.getConnection(
                                ServicePostgres.jdbcUrl("wallet"),
                                "wallet_migrator",
                                "wallet_migrator");
                PreparedStatement update =
                        owner.prepareStatement(
                                "UPDATE posting SET amount = amount + 0.01"
                                        + " WHERE journal_entry_id = ? AND ledger_account_id = ?")) {
            update.setObject(1, journalEntryId);
            update.setObject(2, accountId);
            assertThat(update.executeUpdate()).isEqualTo(1);
        }
    }

    private List<LedgerDiscrepancyRecord> recordedFor(UUID accountId) {
        return dsl.selectFrom(LEDGER_DISCREPANCY)
                .where(LEDGER_DISCREPANCY.LEDGER_ACCOUNT_ID.eq(accountId))
                .fetch();
    }

    private double open(LedgerDiscrepancyKind kind) {
        return dsl.fetchCount(
                LEDGER_DISCREPANCY,
                LEDGER_DISCREPANCY.KIND.eq(kind).and(LEDGER_DISCREPANCY.RESOLVED_AT.isNull()));
    }
}
