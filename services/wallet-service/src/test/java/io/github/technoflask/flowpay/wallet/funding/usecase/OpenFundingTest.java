package io.github.technoflask.flowpay.wallet.funding.usecase;

import static io.github.technoflask.flowpay.platform.testing.TestBarriers.runAtOnce;
import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.money.Currency;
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
import io.github.technoflask.flowpay.wallet.funding.usecase.exception.FundingMismatchException;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.protocol.WalletNotProvisionedException;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Open Funding against the migrated database, on the REGULAR tier: Funding Maximum ₹50,000, Funding
 * Limit ₹1,00,000 over 24 hours, Balance Cap ₹2,00,000.
 */
@SpringBootTest
class OpenFundingTest {

    /** Under the connection pool (10), so each holds a connection while it waits on the lock. */
    private static final int AT_ONCE = 8;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private OpenFunding openFunding;
    @Autowired private TestFundings testFundings;
    @Autowired private FundingRepository fundings;
    @Autowired private TestLedger ledger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;

    private Wallet wallet;

    @BeforeEach
    void wallet() {
        wallet = TestWallets.provision(provision, tx);
    }

    @Test
    void opensAPendingFundingKeyedByTheTopUpAndMovesNoMoney() {
        UUID topUp = UuidV7.generate();

        OpenFunding.Result result = open(topUp, "500.00");

        assertThat(result).isInstanceOf(OpenFunding.Opened.class);
        Funding funding = fundings.find(topUp).orElseThrow();
        assertThat(funding.status()).isEqualTo(FundingStatus.PENDING);
        assertThat(funding.walletId()).isEqualTo(wallet.id());
        assertThat(funding.amount()).isEqualTo(inr("500.00"));
        assertThat(result.funding()).isEqualTo(funding);
        assertThat(ledger.held(wallet.id(), Currency.INR)).isEqualTo(inr("0"));
    }

    /** Acceptance criterion 1, for Open Funding: twice with one top-up id is once. */
    @Test
    void aRetryReturnsTheFirstRunsFundingAndWritesNothing() {
        UUID topUp = UuidV7.generate();
        Funding first = open(topUp, "500.00").funding();

        OpenFunding.Result retry = open(topUp, "500.00");

        assertThat(retry).isInstanceOf(OpenFunding.Opened.class);
        assertThat(retry.funding()).isEqualTo(first);
        // One reservation, not two.
        assertThat(fundings.pendingTotal(wallet.id(), Currency.INR)).isEqualTo(inr("500.00"));
    }

    /** S-18.5: a stored decline is the answer, even after room has opened up. */
    @Test
    void aRetryOfADeclineStaysDeclined() {
        UUID first = UuidV7.generate();
        open(first, "50000");
        open(UuidV7.generate(), "50000");
        UUID refused = UuidV7.generate();
        assertThat(open(refused, "1")).isInstanceOf(OpenFunding.Declined.class);
        // Room again: the first reservation is released.
        Funding pending = fundings.find(first).orElseThrow();
        fundings.settle(pending.cancel(Timestamps.now(Clock.systemUTC())));

        assertThat(open(refused, "1")).isInstanceOf(OpenFunding.Declined.class);
        assertThat(open(UuidV7.generate(), "1")).isInstanceOf(OpenFunding.Opened.class);
    }

    @Test
    void theSameTopUpIdForAnotherAmountIsRefusedAndWritesNothing() {
        UUID topUp = UuidV7.generate();
        Funding first = open(topUp, "500.00").funding();

        assertThatThrownBy(() -> open(topUp, "600.00"))
                .isInstanceOf(FundingMismatchException.class);
        assertThat(fundings.find(topUp)).contains(first);
    }

    @Test
    void theSameTopUpIdForAnotherWalletIsRefused() {
        UUID topUp = UuidV7.generate();
        open(topUp, "500.00");
        Wallet other = TestWallets.provision(provision, tx);

        assertThatThrownBy(() -> openFunding.open(topUp, other.customerId(), inr("500.00")))
                .isInstanceOf(FundingMismatchException.class);
    }

    @Test
    void aCustomerWithoutAWalletIsRefusedAndNothingIsWritten() {
        UUID topUp = UuidV7.generate();

        assertThatThrownBy(() -> openFunding.open(topUp, UUID.randomUUID(), inr("500.00")))
                .isInstanceOf(WalletNotProvisionedException.class);
        assertThat(fundings.find(topUp)).isEmpty();
    }

    @Test
    void aWalletThatIsNotOpenDeclines() {
        TestWallets.setStatus(wallet.id(), WalletStatus.FROZEN);

        Funding declined = declined(open(UuidV7.generate(), "500.00"));

        assertThat(declined.declineReason()).isEqualTo(FundingDeclineReason.WALLET_NOT_OPEN);
        assertThat(declined.limitValue()).isNull();
    }

    @Test
    void theFundingMaximumIsAllowedAndAPaisaMoreDeclines() {
        assertThat(open(UuidV7.generate(), "50000")).isInstanceOf(OpenFunding.Opened.class);

        Funding declined = declined(open(UuidV7.generate(), "50000.01"));

        assertThat(declined.declineReason())
                .isEqualTo(FundingDeclineReason.WALLET_FUNDING_MAXIMUM_EXCEEDED);
        assertThat(declined.limitValue()).isEqualTo(inr("50000.00"));
        assertThat(declined.settledAt()).isEqualTo(declined.createdAt());
        assertThat(fundings.find(declined.id())).contains(declined);
    }

    /** S-18.1: a Pending Funding is a reservation, so it counts like a Completed one. */
    @Test
    void pendingFundingsCountTowardsTheFundingLimit() {
        open(UuidV7.generate(), "50000");
        open(UuidV7.generate(), "50000");

        Funding declined = declined(open(UuidV7.generate(), "0.01"));

        assertThat(declined.declineReason())
                .isEqualTo(FundingDeclineReason.WALLET_FUNDING_LIMIT_EXCEEDED);
        assertThat(declined.limitValue()).isEqualTo(inr("100000.00"));
    }

    @Test
    void completedFundingsInTheWindowCountAndOlderOnesDoNot() {
        testFundings.fund(wallet, "60000");
        assertThat(open(UuidV7.generate(), "40000.01")).isInstanceOf(OpenFunding.Declined.class);

        TestWallets.ageFundings(wallet.id(), Duration.ofHours(25));

        assertThat(open(UuidV7.generate(), "50000")).isInstanceOf(OpenFunding.Opened.class);
    }

    @Test
    void aCancelledFundingReleasesItsReservation() {
        UUID first = UuidV7.generate();
        open(first, "50000");
        open(UuidV7.generate(), "50000");
        fundings.settle(
                fundings.find(first).orElseThrow().cancel(Timestamps.now(Clock.systemUTC())));

        assertThat(open(UuidV7.generate(), "50000")).isInstanceOf(OpenFunding.Opened.class);
    }

    /**
     * S-18.3: what the Wallet holds plus its Pending Fundings is what it would hold. ₹1,50,000 is
     * held from Fundings outside the window, so only the Balance Cap is in play.
     */
    @Test
    void pendingFundingsCountTowardsTheBalanceCap() {
        testFundings.fund(wallet, "100000");
        testFundings.fund(wallet, "50000");
        TestWallets.ageFundings(wallet.id(), Duration.ofHours(25));
        assertThat(open(UuidV7.generate(), "40000")).isInstanceOf(OpenFunding.Opened.class);

        Funding declined = declined(open(UuidV7.generate(), "10000.01"));

        assertThat(declined.declineReason())
                .isEqualTo(FundingDeclineReason.WALLET_BALANCE_CAP_EXCEEDED);
        assertThat(declined.limitValue()).isEqualTo(inr("200000.00"));
        // Reaching the cap exactly is allowed.
        assertThat(open(UuidV7.generate(), "10000")).isInstanceOf(OpenFunding.Opened.class);
    }

    /**
     * Acceptance criterion 2: ₹1,00,000 of room, ₹20,000 each. Exactly five open, however many
     * arrive at once, because every Open Funding of a Wallet queues on its lock.
     */
    @Test
    void concurrentOpenFundingsCannotJointlyExceedTheFundingLimit() throws Exception {
        List<Supplier<OpenFunding.Result>> opens = new ArrayList<>();
        for (int i = 0; i < AT_ONCE; i++) {
            opens.add(() -> open(UuidV7.generate(), "20000"));
        }

        List<OpenFunding.Result> results = runAtOnce(opens);

        assertThat(results).filteredOn(OpenFunding.Opened.class::isInstance).hasSize(5);
        assertThat(results)
                .filteredOn(OpenFunding.Declined.class::isInstance)
                .extracting(r -> r.funding().declineReason())
                .containsOnly(FundingDeclineReason.WALLET_FUNDING_LIMIT_EXCEEDED)
                .hasSize(AT_ONCE - 5);
        assertThat(fundings.pendingTotal(wallet.id(), Currency.INR)).isEqualTo(inr("100000.00"));
    }

    /**
     * A retry can overlap its first run (an activity timed out while still running). The second
     * waits on the Wallet's lock, then finds the committed row: one Funding, the same answer.
     */
    @Test
    void concurrentRunsOfOneTopUpOpenOneFunding() throws Exception {
        UUID topUp = UuidV7.generate();
        List<Supplier<OpenFunding.Result>> opens = new ArrayList<>();
        for (int i = 0; i < AT_ONCE; i++) {
            opens.add(() -> open(topUp, "500.00"));
        }

        List<OpenFunding.Result> results = runAtOnce(opens);

        assertThat(results).allMatch(OpenFunding.Opened.class::isInstance);
        assertThat(results)
                .extracting(OpenFunding.Result::funding)
                .containsOnly(results.get(0).funding());
        assertThat(fundings.pendingTotal(wallet.id(), Currency.INR)).isEqualTo(inr("500.00"));
    }

    private OpenFunding.Result open(UUID topUp, String amount) {
        return openFunding.open(topUp, wallet.customerId(), inr(amount));
    }

    private static Funding declined(OpenFunding.Result result) {
        assertThat(result).isInstanceOf(OpenFunding.Declined.class);
        return result.funding();
    }
}
