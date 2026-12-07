package io.github.technoflask.flowpay.wallet.dispute.usecase;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static io.github.technoflask.flowpay.wallet.jooq.tables.LedgerAccount.LEDGER_ACCOUNT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldForfeited;
import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldReleased;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestBarriers;
import io.github.technoflask.flowpay.wallet.TestDisputes;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestLedger;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHold;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHoldStatus;
import io.github.technoflask.flowpay.wallet.dispute.persistence.DisputeHoldRepository;
import io.github.technoflask.flowpay.wallet.dispute.usecase.exception.DisputeHoldConflictException;
import io.github.technoflask.flowpay.wallet.dispute.usecase.exception.DisputeHoldNotFoundException;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.transfer.usecase.SendTransfer;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Releasing and forfeiting a dispute hold against the wallet database: where the money goes, what a
 * retry gets, and the contradictions it refuses. Funding Clearing is shared by every test in the
 * JVM, so it is only compared before and after.
 */
@SpringBootTest
class ResolveDisputeHoldTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private ResolveDisputeHold resolve;
    @Autowired private HoldForDispute holdForDispute;
    @Autowired private DisputeHoldRepository holds;
    @Autowired private TestFundings testFundings;
    @Autowired private TestDisputes disputes;
    @Autowired private SendTransfer sendTransfer;
    @Autowired private TestLedger ledger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;

    private Wallet wallet;
    private Funding topUp;
    private String disputeId;
    private UUID clearing;

    @BeforeEach
    void setUp() {
        wallet = TestWallets.provision(provision, tx);
        topUp = testFundings.topUp(wallet, "500");
        disputeId = "du_" + UuidV7.generate();
        clearing = ledger.systemAccountId(LedgerAccountKind.FUNDING_CLEARING, Currency.INR);
    }

    @Test
    void aReleaseMovesTheHeldMoneyBackToTheMainBalance() {
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));

        DisputeHold released = resolve.release(disputeId);

        assertThat(released.status()).isEqualTo(DisputeHoldStatus.RELEASED);
        assertThat(released.resolutionJournalEntryId()).isNotNull();
        assertThat(released.resolvedAt()).isNotNull();
        assertThat(holds.find(disputeId)).contains(released);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("500"));
        assertThat(disputes.disputedBalance(wallet.id())).isEqualTo(inr("0"));
    }

    /** A loss: the held money goes to Funding Clearing, undoing the top-up in our books. */
    @Test
    void aForfeitMovesTheHeldMoneyToFundingClearing() {
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));
        Money clearingBefore = balance(clearing);

        DisputeHold forfeited = resolve.forfeit(disputeId);

        assertThat(forfeited.status()).isEqualTo(DisputeHoldStatus.FORFEITED);
        assertThat(balance(clearing)).isEqualTo(clearingBefore.plus(inr("300")));
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("200"));
        assertThat(disputes.disputedBalance(wallet.id())).isEqualTo(inr("0"));
    }

    /** Each outcome is announced once, with what was held and the top-up it was held for. */
    @Test
    void announcesTheOutcomeOnceEvenWhenRetried() {
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));
        // One dispute per top-up, so the lost one is on a second.
        Funding second = testFundings.topUp(wallet, "100");
        String lost = "du_" + UuidV7.generate();
        holdForDispute.hold(lost, second.id(), inr("100"));

        resolve.release(disputeId);
        resolve.release(disputeId);
        resolve.forfeit(lost);

        assertThat(disputes.events(wallet.id(), DisputeHoldReleased.TYPE))
                .singleElement()
                .satisfies(
                        event -> {
                            assertThat(event.get("heldAmount").asString()).isEqualTo("300.00");
                            assertThat(event.get("fundingId").asString())
                                    .isEqualTo(topUp.id().toString());
                            assertThat(event.get("fundingAmount").asString()).isEqualTo("500.00");
                        });
        assertThat(disputes.events(wallet.id(), DisputeHoldForfeited.TYPE))
                .singleElement()
                .satisfies(
                        event ->
                                assertThat(event.get("heldAmount").asString()).isEqualTo("100.00"));
    }

    @Test
    void aRetriedResolutionReturnsTheFirstAndMovesNothingMore() {
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));
        DisputeHold first = resolve.forfeit(disputeId);
        Money clearingAfter = balance(clearing);

        assertThat(resolve.forfeit(disputeId)).isEqualTo(first);
        assertThat(balance(clearing)).isEqualTo(clearingAfter);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("200"));
    }

    /** Released then forfeited, or the reverse: the outcomes contradict, so nothing moves. */
    @Test
    void resolvingTheOtherWayIsAConflict() {
        String forfeitedId = "du_" + UuidV7.generate();
        Funding second = testFundings.topUp(wallet, "100");
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));
        holdForDispute.hold(forfeitedId, second.id(), inr("100"));
        resolve.release(disputeId);
        resolve.forfeit(forfeitedId);

        assertThatThrownBy(() -> resolve.forfeit(disputeId))
                .isInstanceOf(DisputeHoldConflictException.class);
        assertThatThrownBy(() -> resolve.release(forfeitedId))
                .isInstanceOf(DisputeHoldConflictException.class);
        assertThat(holds.find(disputeId).orElseThrow().status())
                .isEqualTo(DisputeHoldStatus.RELEASED);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("500"));
    }

    /** A zero hold resolves like any other, with no Journal Entry and no locked Clearing. */
    @Test
    void aZeroHoldResolvesWithoutMovingMoney() {
        Wallet payee = TestWallets.provision(provision, tx);
        sendTransfer.send(wallet.customerId(), payee.handle(), inr("500"), null);
        holdForDispute.hold(disputeId, topUp.id(), inr("500"));
        Money clearingBefore = balance(clearing);

        DisputeHold forfeited = resolve.forfeit(disputeId);

        assertThat(forfeited.status()).isEqualTo(DisputeHoldStatus.FORFEITED);
        assertThat(forfeited.resolutionJournalEntryId()).isNull();
        assertThat(balance(clearing)).isEqualTo(clearingBefore);
        assertThat(disputes.events(wallet.id(), DisputeHoldForfeited.TYPE)).isEmpty();
    }

    @Test
    void anUnknownDisputeIsNotFound() {
        assertThatThrownBy(() -> resolve.release(disputeId))
                .isInstanceOf(DisputeHoldNotFoundException.class);
        assertThatThrownBy(() -> resolve.forfeit(disputeId))
                .isInstanceOf(DisputeHoldNotFoundException.class);
    }

    /** S-22.10: release and forfeit run whatever the Wallet's status. */
    @Test
    void releasesOnAFrozenWallet() {
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));
        TestWallets.setStatus(wallet.id(), WalletStatus.FROZEN);

        resolve.release(disputeId);

        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("500"));
    }

    /**
     * A release and a forfeit of one hold at the same moment: both take the Wallet lock, so one
     * runs whole and the other then sees its outcome and refuses. The money moves once.
     */
    @Test
    void aReleaseAndAForfeitAtOnceResolveOnce() throws Exception {
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));
        Supplier<String> release = () -> attempt(() -> resolve.release(disputeId));
        Supplier<String> forfeit = () -> attempt(() -> resolve.forfeit(disputeId));

        List<String> results = TestBarriers.runAtOnce(List.of(release, forfeit));

        assertThat(results).containsOnlyOnce("CONFLICT");
        assertThat(disputes.disputedBalance(wallet.id())).isEqualTo(inr("0"));
        DisputeHoldStatus outcome = holds.find(disputeId).orElseThrow().status();
        assertThat(ledger.mainBalance(wallet.id()))
                .isEqualTo(outcome == DisputeHoldStatus.RELEASED ? inr("500") : inr("200"));
    }

    private static String attempt(Supplier<DisputeHold> resolution) {
        try {
            return resolution.get().status().name();
        } catch (DisputeHoldConflictException e) {
            return "CONFLICT";
        }
    }

    private Money balance(UUID account) {
        return dsl.selectFrom(LEDGER_ACCOUNT)
                .where(LEDGER_ACCOUNT.ID.eq(account))
                .fetchSingle(row -> new Money(row.getBalance(), Currency.INR));
    }
}
