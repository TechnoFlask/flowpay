package io.github.technoflask.flowpay.wallet.transfer.usecase;

import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Posting.POSTING;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestBarriers;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundWallet;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * #36's two concurrency criteria against the wallet database: no deadlock between Transfers in
 * opposite directions, and no overdraft from many Transfers out of one Wallet. Each is checked on
 * the balance and on the sum of its Postings, which must agree. {@link SendTransferLockOrderTest}
 * proves the lock order itself.
 */
@SpringBootTest
class SendTransferConcurrencyTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private SendTransfer sendTransfer;
    @Autowired private FundWallet fundWallet;
    @Autowired private Ledger ledger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;

    private Wallet asha;
    private Wallet ravi;

    @BeforeEach
    void setUp() {
        asha = TestWallets.provision(provision, tx);
        ravi = TestWallets.provision(provision, tx);
    }

    /**
     * Opposite directions between the same two Wallets at once: the locks are taken in id order, so
     * they queue instead of deadlocking, and no money is created or lost.
     */
    @Test
    void oppositeTransfersBetweenTwoWalletsDoNotDeadlock() throws Exception {
        fund(asha, "100");
        fund(ravi, "100");
        warmUp();
        List<Supplier<SendTransfer.Result>> sends = new ArrayList<>();
        // 8 at once: under the connection pool (10), so each holds a connection while it waits.
        for (int i = 0; i < 4; i++) {
            sends.add(() -> send(asha, ravi, "10"));
            sends.add(() -> send(ravi, asha, "10"));
        }

        List<SendTransfer.Result> results = runAtOnce(sends);

        assertThat(results)
                .allSatisfy(r -> assertThat(r).isInstanceOf(SendTransfer.Completed.class));
        for (Wallet wallet : List.of(asha, ravi)) {
            assertMainBalanceIs(wallet, "100");
        }
    }

    /**
     * Many Transfers from one Wallet at once never overdraw it: each checks the balance under the
     * lock the posting uses, so exactly as many complete as the money covers.
     */
    @Test
    void concurrentTransfersFromOneWalletNeverOverdrawIt() throws Exception {
        Wallet third = TestWallets.provision(provision, tx);
        fund(asha, "50");
        warmUp();
        List<Supplier<SendTransfer.Result>> sends = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            Wallet to = i % 2 == 0 ? ravi : third;
            sends.add(() -> send(asha, to, "10"));
        }

        List<SendTransfer.Result> results = runAtOnce(sends);

        assertThat(results).filteredOn(SendTransfer.Completed.class::isInstance).hasSize(5);
        assertThat(results)
                .filteredOn(SendTransfer.Declined.class::isInstance)
                .hasSize(3)
                .allSatisfy(
                        r ->
                                assertThat(r.transfer().declineReason())
                                        .isEqualTo(
                                                TransferDeclineReason
                                                        .WALLET_INSUFFICIENT_MAIN_BALANCE));
        assertMainBalanceIs(asha, "0");
    }

    /**
     * One Transfer between two other Wallets before the threads start, so the first concurrent one
     * doesn't pay for cold connections and query rendering while the others queue on its lock.
     */
    private void warmUp() {
        Wallet from = TestWallets.provision(provision, tx);
        Wallet to = TestWallets.provision(provision, tx);
        fund(from, "1");
        assertThat(send(from, to, "1")).isInstanceOf(SendTransfer.Completed.class);
    }

    /** Runs every send on its own thread, all released together, and waits for them all. */
    private List<SendTransfer.Result> runAtOnce(List<Supplier<SendTransfer.Result>> sends)
            throws Exception {
        CyclicBarrier start = new CyclicBarrier(sends.size());
        // One thread each: the barrier needs every party running at once.
        ExecutorService threads = Executors.newFixedThreadPool(sends.size());
        List<CompletableFuture<SendTransfer.Result>> futures = new ArrayList<>();
        for (Supplier<SendTransfer.Result> send : sends) {
            futures.add(
                    CompletableFuture.supplyAsync(
                            () -> {
                                TestBarriers.awaitAll(start);
                                return send.get();
                            },
                            threads));
        }
        try {
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new))
                    .get(60, TimeUnit.SECONDS);
        } finally {
            threads.shutdownNow();
        }
        List<SendTransfer.Result> results = new ArrayList<>();
        for (CompletableFuture<SendTransfer.Result> future : futures) {
            results.add(future.get());
        }
        return results;
    }

    /** The stored balance, and the sum of the Postings that made it, are both this amount. */
    private void assertMainBalanceIs(Wallet wallet, String amount) {
        UUID account = ledger.mainBalanceId(wallet.id());
        assertThat(balance(account)).isEqualByComparingTo(amount);
        assertThat(sumOfPostings(account)).isEqualByComparingTo(amount);
    }

    private SendTransfer.Result send(Wallet from, Wallet to, String amount) {
        return sendTransfer.send(
                from.customerId(),
                to.handle(),
                Money.parse(amount, Currency.INR),
                Optional.empty());
    }

    private void fund(Wallet wallet, String amount) {
        assertThat(fundWallet.fund(wallet.customerId(), Money.parse(amount, Currency.INR)))
                .isInstanceOf(FundWallet.Completed.class);
    }

    private BigDecimal balance(UUID account) {
        return dsl.select(LEDGER_ACCOUNT.BALANCE)
                .from(LEDGER_ACCOUNT)
                .where(LEDGER_ACCOUNT.ID.eq(account))
                .fetchSingle(LEDGER_ACCOUNT.BALANCE);
    }

    private BigDecimal sumOfPostings(UUID account) {
        return dsl.select(DSL.sum(POSTING.AMOUNT))
                .from(POSTING)
                .where(POSTING.LEDGER_ACCOUNT_ID.eq(account))
                .fetchSingle()
                .value1();
    }
}
