package io.github.technoflask.flowpay.wallet.ledger.protocol;

import static io.github.technoflask.flowpay.wallet.jooq.tables.JournalEntry.JOURNAL_ENTRY;
import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Posting.POSTING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestBarriers;
import io.github.technoflask.flowpay.wallet.TestDisputes;
import io.github.technoflask.flowpay.wallet.TestLedger;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Posting to the Ledger against the wallet database, as {@code wallet_app}: locking in id order,
 * posting, and its own invariants; and what {@link ReadLedger} says a Wallet holds. Funding
 * Clearing is shared by every test in the JVM, so its balance is only ever compared before and
 * after.
 */
@SpringBootTest
class PostToLedgerTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private PostToLedger ledger;
    @Autowired private ReadLedger readLedger;
    @Autowired private TestLedger testLedger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;
    @Autowired private TestDisputes disputes;

    private UUID clearing;
    private UUID mainA;
    private UUID mainB;

    @BeforeEach
    void setUp() {
        clearing = testLedger.systemAccountId(LedgerAccountKind.FUNDING_CLEARING, Currency.INR);
        mainA = testLedger.mainBalanceId(TestWallets.provision(provision, tx).id());
        mainB = testLedger.mainBalanceId(TestWallets.provision(provision, tx).id());
    }

    @Test
    void postsAJournalEntryAndMovesBothBalances() {
        Money clearingBefore = balance(clearing);
        JournalEntry entry = JournalEntry.move(inr("150.75"), clearing, mainA, now());

        tx.executeWithoutResult(status -> ledger.post(lock(clearing, mainA), entry));

        assertThat(balance(mainA)).isEqualTo(inr("150.75"));
        assertThat(balance(clearing)).isEqualTo(clearingBefore.minus(inr("150.75")));
        assertThat(dsl.fetchCount(JOURNAL_ENTRY, JOURNAL_ENTRY.ID.eq(entry.id()))).isEqualTo(1);
        assertThat(
                        dsl.select(POSTING.LEDGER_ACCOUNT_ID, POSTING.AMOUNT)
                                .from(POSTING)
                                .where(POSTING.JOURNAL_ENTRY_ID.eq(entry.id()))
                                .fetchMap(POSTING.LEDGER_ACCOUNT_ID, POSTING.AMOUNT))
                .hasSize(2)
                .hasEntrySatisfying(clearing, a -> assertThat(a).isEqualByComparingTo("-150.75"))
                .hasEntrySatisfying(mainA, a -> assertThat(a).isEqualByComparingTo("150.75"));
        assertThat(balance(mainA).amount()).isEqualByComparingTo(sumOfPostings(mainA));
    }

    @Test
    void locksAndReadsTheAccountsInIdOrder() {
        LockedLedgerAccounts locked = tx.execute(status -> lock(mainB, mainA));

        assertThat(locked.get(mainA).id()).isEqualTo(mainA);
        assertThat(locked.get(mainB).balance()).isEqualTo(inr("0"));
    }

    /** Every account of the Wallet, with the others, in one lock: so it can say what it holds. */
    @Test
    void locksAWholeWalletWithTheOtherAccounts() {
        UUID wallet = TestWallets.provision(provision, tx).id();
        UUID main = testLedger.mainBalanceId(wallet);

        LockedLedgerAccounts locked =
                tx.execute(
                        status ->
                                ledger.lockWithWholeWallet(
                                        wallet, List.of(clearing), Currency.INR));

        assertThat(locked.mainBalanceOf(wallet).id()).isEqualTo(main);
        assertThat(locked.get(clearing).id()).isEqualTo(clearing);
        assertThat(locked.heldBy(wallet)).isEqualTo(inr("0"));
        assertThat(readLedger.held(wallet, Currency.INR)).isEqualTo(inr("0"));
    }

    /**
     * A Wallet with money in two Customer Ledger Accounts: the whole-Wallet lock takes the Disputed
     * account too, and what the Wallet holds (what the Balance Cap counts) is both together.
     */
    @Test
    void whatAWalletHoldsCountsItsDisputedAccount() {
        UUID wallet = TestWallets.provision(provision, tx).id();
        UUID main = testLedger.mainBalanceId(wallet);
        UUID disputed = disputes.disputedAccountId(wallet);
        tx.executeWithoutResult(
                status ->
                        ledger.post(
                                lock(clearing, main),
                                JournalEntry.move(inr("300.00"), clearing, main, now())));
        disputes.hold(wallet, inr("120.50"));

        LockedLedgerAccounts locked =
                tx.execute(status -> ledger.lockWithWholeWallet(wallet, List.of(), Currency.INR));

        assertThat(locked.mainBalanceOf(wallet).balance()).isEqualTo(inr("179.50"));
        assertThat(locked.get(disputed).balance()).isEqualTo(inr("120.50"));
        assertThat(locked.heldBy(wallet)).isEqualTo(inr("300.00"));
        assertThat(readLedger.held(wallet, Currency.INR)).isEqualTo(inr("300.00"));
    }

    @Test
    void refusesToLockAWalletWithNoAccounts() {
        assertThatIllegalStateException()
                .isThrownBy(
                        () ->
                                tx.execute(
                                        status ->
                                                ledger.lockWithWholeWallet(
                                                        UUID.randomUUID(),
                                                        List.of(clearing),
                                                        Currency.INR)));
    }

    /** A plain lock knows nothing about whole Wallets, so it can't be used for a holding check. */
    @Test
    void aPlainLockCannotSayWhatAWalletHolds() {
        UUID wallet = TestWallets.provision(provision, tx).id();
        UUID main = testLedger.mainBalanceId(wallet);

        LockedLedgerAccounts locked = tx.execute(status -> lock(main));

        assertThatIllegalStateException().isThrownBy(() -> locked.heldBy(wallet));
    }

    /** A System kind only: a Customer kind belongs to a Wallet. */
    @Test
    void refusesACustomerKindAsASystemAccount() {
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                tx.execute(
                                        status ->
                                                ledger.systemAccountId(
                                                        LedgerAccountKind.MAIN_BALANCE,
                                                        Currency.INR)));
    }

    @Test
    void neverTakesACustomerLedgerAccountBelowZeroAndWritesNothing() {
        JournalEntry overdraft = JournalEntry.move(inr("0.01"), mainA, mainB, now());

        assertThatIllegalStateException()
                .isThrownBy(
                        () ->
                                tx.executeWithoutResult(
                                        status -> ledger.post(lock(mainA, mainB), overdraft)));

        assertThat(balance(mainA)).isEqualTo(inr("0"));
        assertThat(balance(mainB)).isEqualTo(inr("0"));
        assertThat(dsl.fetchCount(JOURNAL_ENTRY, JOURNAL_ENTRY.ID.eq(overdraft.id()))).isZero();
    }

    @Test
    void refusesToPostOnAnAccountItDidNotLock() {
        JournalEntry entry = JournalEntry.move(inr("1"), clearing, mainA, now());

        assertThatIllegalArgumentException()
                .isThrownBy(
                        () -> tx.executeWithoutResult(status -> ledger.post(lock(mainA), entry)));
        assertThat(balance(mainA)).isEqualTo(inr("0"));
    }

    /** A second post from the same locked snapshot is stale; the stored balance says so. */
    @Test
    void refusesAStaleSnapshot() {
        assertThatIllegalStateException()
                .isThrownBy(
                        () ->
                                tx.executeWithoutResult(
                                        status -> {
                                            LockedLedgerAccounts locked = lock(clearing, mainA);
                                            ledger.post(
                                                    locked,
                                                    JournalEntry.move(
                                                            inr("1"), clearing, mainA, now()));
                                            ledger.post(
                                                    locked,
                                                    JournalEntry.move(
                                                            inr("1"), clearing, mainA, now()));
                                        }))
                .withMessageContaining("changed since it was locked");
        assertThat(balance(mainA)).isEqualTo(inr("0"));
    }

    @Test
    void refusesAnAccountThatDoesNotExist() {
        UUID missing = UUID.randomUUID();

        assertThatIllegalArgumentException()
                .isThrownBy(() -> tx.execute(status -> lock(mainA, missing)))
                .withMessageContaining(missing.toString());
    }

    @Test
    void needsATransaction() {
        assertThatThrownBy(() -> lock(mainA)).isInstanceOf(IllegalTransactionStateException.class);
        assertThatThrownBy(() -> ledger.mainBalanceId(UUID.randomUUID()))
                .isInstanceOf(IllegalTransactionStateException.class);
    }

    /**
     * Two movements over the same accounts, asked for in opposite orders, at the same moment: both
     * lock in id order, so one waits for the other instead of deadlocking.
     */
    @Test
    void oppositeOrdersQueueInsteadOfDeadlocking() throws Exception {
        CyclicBarrier start = new CyclicBarrier(2);
        ExecutorService threads = Executors.newFixedThreadPool(2);
        try {
            CompletableFuture<Void> forward =
                    CompletableFuture.runAsync(
                            () -> lockAndHold(List.of(mainA, mainB), start), threads);
            CompletableFuture<Void> backward =
                    CompletableFuture.runAsync(
                            () -> lockAndHold(List.of(mainB, mainA), start), threads);

            CompletableFuture.allOf(forward, backward).get(20, TimeUnit.SECONDS);
        } finally {
            threads.shutdownNow();
        }
    }

    /** A caller that set no lock timeout gets the Ledger's, so a stuck lock fails fast (55P03). */
    @Test
    void aLockWaitWithoutATimeoutGetsTheLedgersDefault() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = holdLock(mainA, locked, release);
        try {
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            long started = System.nanoTime();

            assertThatThrownBy(() -> tx.execute(status -> lock(mainA)))
                    .satisfies(e -> assertThat(sqlState(e)).isEqualTo("55P03"));

            Duration waited = Duration.ofNanos(System.nanoTime() - started);
            assertThat(waited)
                    .isGreaterThanOrEqualTo(PostToLedger.DEFAULT_LOCK_TIMEOUT.minusMillis(100))
                    .isLessThan(PostToLedger.DEFAULT_LOCK_TIMEOUT.plusSeconds(10));
        } finally {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }
    }

    /** A caller's own lock timeout (the idempotent request's) is kept, not replaced. */
    @Test
    void keepsTheCallersOwnLockTimeout() throws Exception {
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = holdLock(mainA, locked, release);
        try {
            assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
            long started = System.nanoTime();

            assertThatThrownBy(
                            () ->
                                    tx.execute(
                                            status -> {
                                                dsl.execute("SET LOCAL lock_timeout = '200ms'");
                                                return lock(mainA);
                                            }))
                    .satisfies(e -> assertThat(sqlState(e)).isEqualTo("55P03"));

            assertThat(Duration.ofNanos(System.nanoTime() - started))
                    .isLessThan(PostToLedger.DEFAULT_LOCK_TIMEOUT);
        } finally {
            release.countDown();
            holder.get(10, TimeUnit.SECONDS);
        }
    }

    private LockedLedgerAccounts lock(UUID... ids) {
        return ledger.lock(List.of(ids), Currency.INR);
    }

    private void lockAndHold(List<UUID> ids, CyclicBarrier start) {
        tx.executeWithoutResult(
                status -> {
                    TestBarriers.awaitAll(start);
                    ledger.lock(ids, Currency.INR);
                    sleep(Duration.ofMillis(300));
                });
    }

    private CompletableFuture<Void> holdLock(
            UUID account, CountDownLatch locked, CountDownLatch release) {
        return CompletableFuture.runAsync(
                () ->
                        tx.executeWithoutResult(
                                status -> {
                                    lock(account);
                                    locked.countDown();
                                    try {
                                        release.await(20, TimeUnit.SECONDS);
                                    } catch (InterruptedException e) {
                                        Thread.currentThread().interrupt();
                                    }
                                }));
    }

    private Money balance(UUID account) {
        return dsl.selectFrom(LEDGER_ACCOUNT)
                .where(LEDGER_ACCOUNT.ID.eq(account))
                .fetchSingle(row -> new Money(row.getBalance(), Currency.INR));
    }

    private BigDecimal sumOfPostings(UUID account) {
        return dsl.select(DSL.sum(POSTING.AMOUNT))
                .from(POSTING)
                .where(POSTING.LEDGER_ACCOUNT_ID.eq(account))
                .fetchSingle()
                .value1();
    }

    private static String sqlState(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
