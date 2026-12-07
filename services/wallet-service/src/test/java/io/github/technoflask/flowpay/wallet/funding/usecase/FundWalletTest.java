package io.github.technoflask.flowpay.wallet.funding.usecase;

import static io.github.technoflask.flowpay.platform.testing.TestBarriers.runAtOnce;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;
import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Outbox.OUTBOX;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Posting.POSTING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.contracts.events.wallet.FundingCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.FundingDeclined;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestLedger;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.funding.protocol.FundingNotFoundException;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.FundingRecord;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.OutboxRecord;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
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
 * FundWallet settles a Pending Funding (S-18.4): money moves from Funding Clearing to the Main
 * Balance in one Journal Entry, a Wallet frozen or closed since admission is Declined, and a
 * Funding is settled once, whatever is retried or races. Funding Clearing is shared across the JVM,
 * so it is compared before and after, never absolutely.
 */
@SpringBootTest
class FundWalletTest {

    /** Under the connection pool (10), so each holds a connection while it waits on the lock. */
    private static final int AT_ONCE = 8;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private FundWallet fundWallet;
    @Autowired private OpenFunding openFunding;
    @Autowired private TestFundings testFundings;
    @Autowired private FundingRepository fundings;
    @Autowired private TestLedger ledger;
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
        Funding pending = testFundings.open(wallet, "500.25");
        BigDecimal clearingBefore = balance(clearing);

        FundWallet.Result result = fundWallet.fund(pending.id());

        assertThat(result).isInstanceOf(FundWallet.Completed.class);
        Funding funding = result.funding();
        assertThat(funding.id()).isEqualTo(pending.id());
        assertThat(funding.status()).isEqualTo(FundingStatus.COMPLETED);
        assertThat(funding.createdAt()).isEqualTo(pending.createdAt());
        assertThat(funding.settledAt()).isNotNull();
        assertThat(fundings.find(pending.id())).contains(funding);

        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("500.25"));
        assertThat(balance(clearing))
                .isEqualByComparingTo(clearingBefore.subtract(amount("500.25")));
        // The reservation became money held: nothing is Pending any more.
        assertThat(fundings.pendingTotal(wallet.id(), Currency.INR)).isEqualTo(inr("0"));

        UUID mainBalance = ledger.mainBalanceId(wallet.id());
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
        Funding funding = testFundings.topUp(wallet, "1500");

        OutboxRecord event = events(FundingCompleted.TYPE).getFirst();
        assertThat(event.getAggregateType()).isEqualTo("wallet");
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

    /** S-18.4: a freeze or close after admission is a new fact; the card is refunded upstream. */
    @ParameterizedTest
    @EnumSource(
            value = WalletStatus.class,
            names = {"FROZEN", "CLOSED"})
    void declinesAWalletNoLongerOpenAndMovesNothing(WalletStatus status) {
        Funding pending = testFundings.open(wallet, "100");
        TestWallets.setStatus(wallet.id(), status);
        BigDecimal clearingBefore = balance(clearing);

        FundWallet.Result result = fundWallet.fund(pending.id());

        assertThat(result).isInstanceOf(FundWallet.Declined.class);
        Funding funding = result.funding();
        assertThat(funding.id()).isEqualTo(pending.id());
        assertThat(funding.declineReason()).isEqualTo(FundingDeclineReason.WALLET_NOT_OPEN);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("0"));
        assertThat(balance(clearing)).isEqualByComparingTo(clearingBefore);

        FundingRecord row = dsl.fetchSingle(FUNDING, FUNDING.ID.eq(funding.id()));
        assertThat(row.getStatus()).isEqualTo(FundingStatus.DECLINED);
        assertThat(row.getJournalEntryId()).isNull();
        assertThat(row.getLimitValue()).isNull();
        assertThat(row.getSettledAt()).isNotNull();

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

    /** Acceptance criterion 1, for FundWallet: a retry returns the outcome and moves nothing. */
    @Test
    void aRetryReturnsTheStoredOutcomeAndMovesNothing() {
        Funding completed = testFundings.topUp(wallet, "500");
        BigDecimal clearingBefore = balance(clearing);

        FundWallet.Result retry = fundWallet.fund(completed.id());

        assertThat(retry).isInstanceOf(FundWallet.Completed.class);
        assertThat(retry.funding()).isEqualTo(completed);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("500"));
        assertThat(balance(clearing)).isEqualByComparingTo(clearingBefore);
        assertThat(events(FundingCompleted.TYPE)).hasSize(1);
    }

    @Test
    void aRetryOfADeclineStaysDeclinedEvenOnceTheWalletIsOpenAgain() {
        Funding pending = testFundings.open(wallet, "100");
        TestWallets.setStatus(wallet.id(), WalletStatus.FROZEN);
        fundWallet.fund(pending.id());
        TestWallets.setStatus(wallet.id(), WalletStatus.OPEN);

        assertThat(fundWallet.fund(pending.id())).isInstanceOf(FundWallet.Declined.class);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("0"));
    }

    @Test
    void aCancelledFundingIsReturnedAsCancelledAndMovesNothing() {
        Funding pending = testFundings.open(wallet, "100");
        fundings.settle(pending.cancel(Timestamps.now(Clock.systemUTC())));

        FundWallet.Result result = fundWallet.fund(pending.id());

        assertThat(result).isInstanceOf(FundWallet.Cancelled.class);
        assertThat(result.funding().status()).isEqualTo(FundingStatus.CANCELLED);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("0"));
    }

    /** A declined Open Funding stores its row too, so a FundWallet after it finds it Declined. */
    @Test
    void aFundingDeclinedAtOpeningIsReturnedDeclined() {
        TestWallets.setStatus(wallet.id(), WalletStatus.FROZEN);
        UUID topUp = UuidV7.generate();
        openFundingDeclined(topUp);

        assertThat(fundWallet.fund(topUp)).isInstanceOf(FundWallet.Declined.class);
    }

    @Test
    void anUnknownTopUpIsNotFoundAndNothingIsWritten() {
        UUID topUp = UuidV7.generate();

        assertThatThrownBy(() -> fundWallet.fund(topUp))
                .isInstanceOf(FundingNotFoundException.class);
        assertThat(fundings.find(topUp)).isEmpty();
    }

    /**
     * A retry can overlap its first run. The second waits on the Funding row, then finds it
     * Completed: the money moves once.
     */
    @Test
    void concurrentRunsOfOneTopUpMoveTheMoneyOnce() throws Exception {
        Funding pending = testFundings.open(wallet, "700");
        List<Supplier<FundWallet.Result>> runs = new ArrayList<>();
        for (int i = 0; i < AT_ONCE; i++) {
            runs.add(() -> fundWallet.fund(pending.id()));
        }

        List<FundWallet.Result> results = runAtOnce(runs);

        assertThat(results).allMatch(FundWallet.Completed.class::isInstance);
        assertThat(results)
                .extracting(FundWallet.Result::funding)
                .containsOnly(results.get(0).funding());
        UUID main = ledger.mainBalanceId(wallet.id());
        assertThat(balance(main)).isEqualByComparingTo("700");
        assertThat(sumOfPostings(main)).isEqualByComparingTo("700");
        assertThat(events(FundingCompleted.TYPE)).hasSize(1);
    }

    /**
     * Completions of one Wallet and of another all queue on the locks and add up exactly: no lost
     * update, no deadlock, and each balance still equals the sum of its Postings.
     */
    @Test
    void concurrentCompletionsAddUpExactly() throws Exception {
        Wallet other = TestWallets.provision(provision, tx);
        int perWallet = AT_ONCE / 2;
        List<Supplier<FundWallet.Result>> runs = new ArrayList<>();
        for (int i = 0; i < perWallet; i++) {
            for (Wallet target : List.of(wallet, other)) {
                UUID topUp = testFundings.open(target, "10.01").id();
                runs.add(() -> fundWallet.fund(topUp));
            }
        }
        BigDecimal clearingBefore = balance(clearing);

        List<FundWallet.Result> results = runAtOnce(runs);

        assertThat(results).allMatch(FundWallet.Completed.class::isInstance);
        BigDecimal expected = amount("10.01").multiply(BigDecimal.valueOf(perWallet));
        for (Wallet target : List.of(wallet, other)) {
            UUID main = ledger.mainBalanceId(target.id());
            assertThat(balance(main)).isEqualByComparingTo(expected);
            assertThat(sumOfPostings(main)).isEqualByComparingTo(expected);
        }
        assertThat(balance(clearing))
                .isEqualByComparingTo(
                        clearingBefore.subtract(expected.multiply(BigDecimal.valueOf(2))));
    }

    private void openFundingDeclined(UUID topUp) {
        assertThat(openFunding.open(topUp, wallet.customerId(), inr("100")))
                .isInstanceOf(OpenFunding.Declined.class);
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

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }

    private static BigDecimal amount(String amount) {
        return new BigDecimal(amount);
    }
}
