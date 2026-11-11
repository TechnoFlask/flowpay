package io.github.technoflask.flowpay.wallet.funding.usecase;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;
import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Outbox.OUTBOX;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Posting.POSTING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.contracts.wallet.FundingCompleted;
import io.github.technoflask.flowpay.contracts.wallet.FundingDeclined;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.FundingRecord;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.OutboxRecord;
import io.github.technoflask.flowpay.wallet.ledger.domain.Currency;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.domain.Money;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * #35's Funding against the wallet database: money moves from Funding Clearing to the Main Balance
 * in one Journal Entry, a Wallet that is not OPEN is Declined, and concurrent Fundings add up.
 * Funding Clearing is shared across the JVM, so it is compared before and after, never absolutely.
 */
@SpringBootTest
class FundWalletTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private FundWallet fundWallet;
    @Autowired private Ledger ledger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;
    @Autowired private ObjectMapper json;

    private Wallet wallet;
    private UUID clearing;

    @BeforeEach
    void setUp() {
        wallet = TestWallets.provision(provision, tx);
        clearing = ledger.systemAccountId(LedgerAccountKind.FUNDING_CLEARING, Currency.INR);
    }

    @Test
    void movesTheMoneyFromFundingClearingToTheMainBalanceInOneJournalEntry() {
        BigDecimal clearingBefore = balance(clearing);

        FundWallet.Result result = fundWallet.fund(wallet.customerId(), inr("500.25"));

        assertThat(result).isInstanceOf(FundWallet.Completed.class);
        Funding funding = result.funding();
        assertThat(funding.status()).isEqualTo(FundingStatus.COMPLETED);
        assertThat(funding.walletId()).isEqualTo(wallet.id());
        assertThat(funding.amount()).isEqualTo(inr("500.25"));

        assertThat(ledger.mainBalance(wallet.id())).contains(inr("500.25"));
        assertThat(balance(clearing))
                .isEqualByComparingTo(clearingBefore.subtract(amount("500.25")));

        FundingRecord row = dsl.fetchSingle(FUNDING, FUNDING.ID.eq(funding.id()));
        assertThat(row.getStatus()).isEqualTo("COMPLETED");
        assertThat(row.getAmount()).isEqualByComparingTo("500.25");
        assertThat(row.getCurrency()).isEqualTo("INR");
        assertThat(row.getDeclineReason()).isNull();
        assertThat(row.getJournalEntryId()).isEqualTo(funding.journalEntryId());
        assertThat(row.getCreatedAt().toInstant()).isEqualTo(funding.createdAt());

        UUID mainBalance = ledger.mainBalanceId(wallet.id()).orElseThrow();
        assertThat(
                        dsl.select(POSTING.LEDGER_ACCOUNT_ID, POSTING.AMOUNT)
                                .from(POSTING)
                                .where(POSTING.JOURNAL_ENTRY_ID.eq(funding.journalEntryId()))
                                .fetchMap(POSTING.LEDGER_ACCOUNT_ID, POSTING.AMOUNT))
                .hasSize(2)
                .hasEntrySatisfying(clearing, a -> assertThat(a).isEqualByComparingTo("-500.25"))
                .hasEntrySatisfying(mainBalance, a -> assertThat(a).isEqualByComparingTo("500.25"));
    }

    @Test
    void announcesTheCompletedFunding() {
        Funding funding = fundWallet.fund(wallet.customerId(), inr("1500")).funding();

        OutboxRecord event = events(FundingCompleted.TYPE).getFirst();
        assertThat(event.getAggregateType()).isEqualTo("wallet");
        assertThat(event.getType()).isEqualTo(FundingCompleted.TYPE);
        assertThat(event.getEventVersion()).isEqualTo((short) FundingCompleted.VERSION);
        assertThat(json.readTree(event.getPayload().data()))
                .isEqualTo(
                        json.valueToTree(
                                Map.of(
                                        "fundingId", funding.id().toString(),
                                        "walletId", wallet.id().toString(),
                                        "customerId", wallet.customerId().toString(),
                                        "amount", "1500.00",
                                        "currency", "INR")));
    }

    @ParameterizedTest
    @EnumSource(
            value = WalletStatus.class,
            names = {"FROZEN", "CLOSED"})
    void declinesAWalletThatIsNotOpenAndMovesNothing(WalletStatus status) {
        TestWallets.setStatus(wallet.id(), status);
        BigDecimal clearingBefore = balance(clearing);

        FundWallet.Result result = fundWallet.fund(wallet.customerId(), inr("100"));

        assertThat(result).isInstanceOf(FundWallet.Declined.class);
        Funding funding = result.funding();
        assertThat(funding.declineReason()).isEqualTo(FundingDeclineReason.WALLET_NOT_OPEN);
        assertThat(ledger.mainBalance(wallet.id())).contains(inr("0"));
        assertThat(balance(clearing)).isEqualByComparingTo(clearingBefore);

        FundingRecord row = dsl.fetchSingle(FUNDING, FUNDING.ID.eq(funding.id()));
        assertThat(row.getStatus()).isEqualTo("DECLINED");
        assertThat(row.getDeclineReason()).isEqualTo("WALLET_NOT_OPEN");
        assertThat(row.getJournalEntryId()).isNull();
        assertThat(row.getLimitValue()).isNull();

        OutboxRecord event = events(FundingDeclined.TYPE).getFirst();
        assertThat(json.readTree(event.getPayload().data()))
                .isEqualTo(
                        json.valueToTree(
                                Map.of(
                                        "fundingId",
                                        funding.id().toString(),
                                        "walletId",
                                        wallet.id().toString(),
                                        "customerId",
                                        wallet.customerId().toString(),
                                        "amount",
                                        "100.00",
                                        "currency",
                                        "INR",
                                        "reason",
                                        "WALLET_NOT_OPEN")));
    }

    @Test
    void aCustomerWithoutAWalletIsNotFoundAndNothingIsWritten() {
        int fundings = dsl.fetchCount(FUNDING);

        assertThatThrownBy(() -> fundWallet.fund(UUID.randomUUID(), inr("100")))
                .isInstanceOf(WalletNotFoundException.class);

        assertThat(dsl.fetchCount(FUNDING)).isEqualTo(fundings);
    }

    @Test
    void refusesANonPositiveAmount() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> fundWallet.fund(wallet.customerId(), inr("0")));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> fundWallet.fund(wallet.customerId(), inr("-5")));
        assertThat(dsl.fetchCount(FUNDING, FUNDING.WALLET_ID.eq(wallet.id()))).isZero();
    }

    /**
     * Concurrent Fundings of one Wallet and of others all queue on the locks and add up exactly: no
     * lost update, no deadlock, and each balance still equals the sum of its Postings.
     */
    @Test
    void concurrentFundingsAddUpExactly() throws Exception {
        Wallet other = TestWallets.provision(provision, tx);
        BigDecimal clearingBefore = balance(clearing);
        // 8 at once: under the connection pool (10), so none waits for a connection, and well
        // inside the 2 s lock timeout while they queue on Funding Clearing.
        int perWallet = 4;
        CyclicBarrier start = new CyclicBarrier(perWallet * 2);
        // One thread each: the barrier needs every party running at once.
        ExecutorService threads = Executors.newFixedThreadPool(perWallet * 2);
        List<CompletableFuture<FundWallet.Result>> fundings = new ArrayList<>();
        for (int i = 0; i < perWallet; i++) {
            for (Wallet target : List.of(wallet, other)) {
                fundings.add(
                        CompletableFuture.supplyAsync(
                                () -> {
                                    await(start);
                                    return fundWallet.fund(target.customerId(), inr("10.01"));
                                },
                                threads));
            }
        }
        try {
            CompletableFuture.allOf(fundings.toArray(CompletableFuture[]::new))
                    .get(60, TimeUnit.SECONDS);
        } finally {
            threads.shutdownNow();
        }

        assertThat(fundings)
                .allSatisfy(f -> assertThat(f.get()).isInstanceOf(FundWallet.Completed.class));
        BigDecimal expected = amount("10.01").multiply(BigDecimal.valueOf(perWallet));
        for (Wallet target : List.of(wallet, other)) {
            UUID main = ledger.mainBalanceId(target.id()).orElseThrow();
            assertThat(balance(main)).isEqualByComparingTo(expected);
            assertThat(sumOfPostings(main)).isEqualByComparingTo(expected);
        }
        assertThat(balance(clearing))
                .isEqualByComparingTo(
                        clearingBefore.subtract(expected.multiply(BigDecimal.valueOf(2))));
    }

    private List<OutboxRecord> events(String type) {
        return dsl.selectFrom(OUTBOX)
                .where(OUTBOX.AGGREGATE_ID.eq(wallet.id()))
                .and(OUTBOX.TYPE.eq(type))
                .orderBy(OUTBOX.OCCURRED_AT, OUTBOX.ID)
                .fetch();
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

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }

    private static BigDecimal amount(String amount) {
        return new BigDecimal(amount);
    }
}
