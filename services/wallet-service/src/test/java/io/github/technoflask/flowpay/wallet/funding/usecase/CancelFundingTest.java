package io.github.technoflask.flowpay.wallet.funding.usecase;

import static io.github.technoflask.flowpay.platform.testing.TestBarriers.runAtOnce;
import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Outbox.OUTBOX;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.contracts.events.wallet.FundingCompleted;
import io.github.technoflask.flowpay.contracts.events.wallet.FundingDeclined;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestLedger;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.funding.protocol.FundingNotFoundException;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Cancel Funding releases a Pending Funding's reservation and moves nothing (S-18.9). A Funding
 * already settled is left as it is, and a cancel racing FundWallet on the same top-up ends with
 * exactly one of them having settled it.
 */
@SpringBootTest
class CancelFundingTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private CancelFunding cancelFunding;
    @Autowired private FundWallet fundWallet;
    @Autowired private TestFundings testFundings;
    @Autowired private FundingRepository fundings;
    @Autowired private TestLedger ledger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;

    private Wallet wallet;

    @BeforeEach
    void setUp() {
        wallet = TestWallets.provision(provision, tx);
    }

    @Test
    void cancelsAPendingFundingAndMovesNothing() {
        Funding pending = testFundings.open(wallet, "300");

        Funding cancelled = cancelFunding.cancel(pending.id());

        assertThat(cancelled.status()).isEqualTo(FundingStatus.CANCELLED);
        assertThat(cancelled.createdAt()).isEqualTo(pending.createdAt());
        assertThat(cancelled.settledAt()).isNotNull();
        assertThat(fundings.find(pending.id())).contains(cancelled);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("0"));
        assertThat(fundings.pendingTotal(wallet.id(), Currency.INR)).isEqualTo(inr("0"));
        assertThat(fundingEvents()).isZero();
    }

    /** The reservation is released by the status change alone: the Funding Limit has room again. */
    @Test
    void releasesTheFundingLimitReservation() {
        Funding first = testFundings.open(wallet, "50000");
        testFundings.open(wallet, "50000");
        assertThat(testFundings.attemptOpen(wallet, "0.01"))
                .isInstanceOf(OpenFunding.Declined.class);

        cancelFunding.cancel(first.id());

        assertThat(testFundings.attemptOpen(wallet, "50000"))
                .isInstanceOf(OpenFunding.Opened.class);
    }

    @Test
    void aRetryReturnsTheCancelledFundingAgain() {
        Funding cancelled = cancelFunding.cancel(testFundings.open(wallet, "300").id());

        assertThat(cancelFunding.cancel(cancelled.id())).isEqualTo(cancelled);
    }

    /**
     * Cancelling after the money arrived changes nothing; the caller reads COMPLETED and alerts.
     */
    @Test
    void aCompletedFundingIsLeftCompleted() {
        Funding completed = testFundings.topUp(wallet, "300");

        assertThat(cancelFunding.cancel(completed.id())).isEqualTo(completed);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("300"));
    }

    @Test
    void aDeclinedFundingIsLeftDeclined() {
        Funding declined = testFundings.declined(wallet, "50000.01");

        Funding result = cancelFunding.cancel(declined.id());

        assertThat(result).isEqualTo(declined);
        assertThat(result.declineReason())
                .isEqualTo(FundingDeclineReason.WALLET_FUNDING_MAXIMUM_EXCEEDED);
    }

    @Test
    void anUnknownTopUpIsNotFoundAndNothingIsWritten() {
        UUID topUp = UuidV7.generate();

        assertThatThrownBy(() -> cancelFunding.cancel(topUp))
                .isInstanceOf(FundingNotFoundException.class);
        assertThat(fundings.find(topUp)).isEmpty();
    }

    /**
     * S-18.4 and S-18.9: whichever takes the Funding row first settles it; the other waits, then
     * finds it settled and returns it unchanged. So both see the same Funding, and the money moved
     * exactly when it is Completed. Which one wins varies, so this is repeated.
     */
    @RepeatedTest(5)
    void aCancelRacingFundWalletSettlesTheFundingOnce() throws Exception {
        Funding pending = testFundings.open(wallet, "250");
        List<Supplier<Funding>> racers =
                List.of(
                        () -> fundWallet.fund(pending.id()).funding(),
                        () -> cancelFunding.cancel(pending.id()));

        List<Funding> results = runAtOnce(racers);

        Funding stored = fundings.find(pending.id()).orElseThrow();
        assertThat(results).containsOnly(stored);
        assertThat(stored.status()).isIn(FundingStatus.COMPLETED, FundingStatus.CANCELLED);
        assertThat(ledger.mainBalance(wallet.id()))
                .isEqualTo(stored.status() == FundingStatus.COMPLETED ? inr("250") : inr("0"));
        assertThat(fundings.pendingTotal(wallet.id(), Currency.INR)).isEqualTo(inr("0"));
    }

    /** The Wallet's Funding events; its WalletProvisioned is not one. */
    private int fundingEvents() {
        return dsl.fetchCount(
                OUTBOX,
                OUTBOX.AGGREGATE_ID.eq(wallet.id()),
                OUTBOX.TYPE.in(FundingCompleted.TYPE, FundingDeclined.TYPE));
    }
}
