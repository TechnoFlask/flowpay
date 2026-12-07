package io.github.technoflask.flowpay.wallet.funding.persistence;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Funding.FUNDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** {@link FundingRepository} against the migrated database, as wallet_app. */
@SpringBootTest
class FundingRepositoryTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    /** Microseconds, as Postgres stores them, so a round trip compares equal. */
    private static final Instant NOW = Instant.now().truncatedTo(ChronoUnit.MICROS);

    private static final Set<FundingStatus> PENDING_OR_COMPLETED =
            Set.of(FundingStatus.PENDING, FundingStatus.COMPLETED);

    @Autowired private FundingRepository fundings;
    @Autowired private ProvisionWallet provision;
    @Autowired private TestFundings testFundings;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;

    private Wallet wallet;

    @BeforeEach
    void wallet() {
        wallet = TestWallets.provision(provision, tx);
    }

    @Test
    void aPendingFundingIsStoredUnderItsTopUpId() {
        Funding pending = pending("500.00", NOW);

        fundings.insert(pending);

        assertThat(fundings.find(pending.id())).contains(pending);
    }

    @Test
    void aMissingFundingIsEmptyToFindAndToLock() {
        UUID unknown = UuidV7.generate();

        assertThat(fundings.find(unknown)).isEmpty();
        Optional<Funding> locked = tx.execute(status -> fundings.lock(unknown));
        assertThat(locked).isEmpty();
    }

    @Test
    void lockReturnsTheRowAsCommitted() {
        Funding pending = pending("500.00", NOW);
        fundings.insert(pending);

        Optional<Funding> locked = tx.execute(status -> fundings.lock(pending.id()));
        assertThat(locked).contains(pending);
    }

    @Test
    void settlingWritesTheOutcomeOnce() {
        Funding pending = pending("500.00", NOW);
        fundings.insert(pending);
        Funding declined =
                pending.decline(
                        FundingDeclineReason.WALLET_NOT_OPEN,
                        null,
                        NOW.plus(Duration.ofMinutes(1)));

        assertThat(fundings.settle(declined)).isTrue();
        assertThat(fundings.find(pending.id())).contains(declined);

        // The database's guard: the stored row is no longer Pending, so a second outcome is not
        // written even if the caller built one from a stale read.
        Funding cancelled = pending.cancel(NOW.plus(Duration.ofMinutes(2)));
        assertThat(fundings.settle(cancelled)).isFalse();
        assertThat(fundings.find(pending.id())).contains(declined);
    }

    @Test
    void settlingAMissingFundingWritesNothing() {
        Funding neverInserted = pending("500.00", NOW);

        assertThat(fundings.settle(neverInserted.cancel(NOW))).isFalse();
    }

    @Test
    void theFundingLimitSumCountsRecentPendingAndCompletedFundingsOnly() {
        Instant since = NOW.minus(Duration.ofHours(24));
        // Counted: a Pending one and a Completed one inside the window.
        fundings.insert(pending("1000.00", NOW));
        testFundings.fund(wallet, "300.00");
        // Not counted: Declined, Cancelled, and a Pending one from before the window.
        fundings.insert(declinedAtOpening("2000.00", NOW));
        Funding toCancel = pending("4000.00", NOW);
        fundings.insert(toCancel);
        fundings.settle(toCancel.cancel(NOW));
        fundings.insert(pending("8000.00", since.minusSeconds(1)));

        assertThat(fundings.sumCreatedSince(wallet.id(), PENDING_OR_COMPLETED, since, Currency.INR))
                .isEqualTo(inr("1300.00"));
    }

    @Test
    void thePendingTotalCountsEveryPendingFundingOfAnyAge() {
        fundings.insert(pending("1000.00", NOW));
        fundings.insert(pending("8000.00", NOW.minus(Duration.ofDays(30))));
        testFundings.fund(wallet, "300.00");
        fundings.insert(declinedAtOpening("2000.00", NOW));

        assertThat(fundings.pendingTotal(wallet.id(), Currency.INR)).isEqualTo(inr("9000.00"));
    }

    @Test
    void anEmptyWalletSumsToZero() {
        assertThat(fundings.pendingTotal(wallet.id(), Currency.INR)).isEqualTo(inr("0"));
        assertThat(fundings.sumCreatedSince(wallet.id(), PENDING_OR_COMPLETED, NOW, Currency.INR))
                .isEqualTo(inr("0"));
    }

    /** V4's column grant: a Funding's amount, Wallet and creation time never change. */
    @Test
    void walletAppCannotChangeWhatAFundingIs() {
        Funding pending = pending("500.00", NOW);
        fundings.insert(pending);

        assertThatThrownBy(
                        () ->
                                dsl.update(FUNDING)
                                        .set(FUNDING.AMOUNT, inr("1.00").amount())
                                        .where(FUNDING.ID.eq(pending.id()))
                                        .execute())
                .isInstanceOf(DataAccessException.class)
                .hasRootCauseMessage("ERROR: permission denied for table funding");
        assertThat(fundings.find(pending.id()).orElseThrow().status())
                .isEqualTo(FundingStatus.PENDING);
    }

    private Funding pending(String amount, Instant createdAt) {
        return Funding.pending(UuidV7.generate(), wallet.id(), inr(amount), createdAt);
    }

    private Funding declinedAtOpening(String amount, Instant now) {
        return Funding.declinedAtOpening(
                UuidV7.generate(),
                wallet.id(),
                inr(amount),
                FundingDeclineReason.WALLET_NOT_OPEN,
                null,
                now);
    }
}
