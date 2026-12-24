package io.github.technoflask.flowpay.wallet.dispute.usecase;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static io.github.technoflask.flowpay.wallet.jooq.tables.DisputeHold.DISPUTE_HOLD;
import static io.github.technoflask.flowpay.wallet.jooq.tables.JournalEntry.JOURNAL_ENTRY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.contracts.events.wallet.DisputeHoldPlaced;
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
import io.github.technoflask.flowpay.wallet.dispute.usecase.exception.DisputeHoldMismatchException;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.protocol.FundingNotFoundException;
import io.github.technoflask.flowpay.wallet.transfer.usecase.SendTransfer;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.jooq.DSLContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Placing a dispute hold against the wallet database: its size, measured once under the Wallet
 * lock; the checks against the Funding; retries; and two first holds at once.
 */
@SpringBootTest
class HoldForDisputeTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private HoldForDispute holdForDispute;
    @Autowired private DisputeHoldRepository holds;
    @Autowired private TestFundings testFundings;
    @Autowired private TestDisputes disputes;
    @Autowired private SendTransfer sendTransfer;
    @Autowired private TestLedger ledger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;
    @Autowired private ObjectMapper json;

    private Wallet wallet;
    private Funding topUp;
    private String disputeId;

    @BeforeEach
    void setUp() {
        wallet = TestWallets.provision(provision, tx);
        topUp = testFundings.topUp(wallet, "500");
        disputeId = "du_" + UuidV7.generate();
    }

    @Test
    void holdsTheDisputedAmountWhenTheMainBalanceCoversIt() {
        DisputeHold hold = holdForDispute.hold(disputeId, topUp.id(), inr("300"));

        assertThat(hold.heldAmount()).isEqualTo(inr("300"));
        assertThat(hold.status()).isEqualTo(DisputeHoldStatus.HELD);
        assertThat(hold.walletId()).isEqualTo(wallet.id());
        assertThat(hold.fundingId()).isEqualTo(topUp.id());
        assertThat(holds.find(disputeId)).contains(hold);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("200"));
        assertThat(disputes.disputedBalance(wallet.id())).isEqualTo(inr("300"));
        assertThat(dsl.fetchCount(JOURNAL_ENTRY, JOURNAL_ENTRY.ID.eq(hold.holdJournalEntryId())))
                .isEqualTo(1);
    }

    /** S-22.3: what's left is held; the rest is the shortfall, the caller's to record. */
    @Test
    void holdsWhatIsLeftWhenTheCustomerHasSpentSome() {
        spend("380");

        DisputeHold hold = holdForDispute.hold(disputeId, topUp.id(), inr("500"));

        assertThat(hold.heldAmount()).isEqualTo(inr("120"));
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("0"));
        assertThat(disputes.disputedBalance(wallet.id())).isEqualTo(inr("120"));
    }

    /**
     * The owner is told, naming the top-up by its amount and opening time, and nothing about who
     * disputed it or why.
     */
    @Test
    void announcesAHoldThatHeldMoney() {
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));

        assertThat(disputes.events(wallet.id(), DisputeHoldPlaced.TYPE))
                .containsExactly(
                        json.valueToTree(
                                Map.of(
                                        "fundingId", topUp.id().toString(),
                                        "walletId", wallet.id().toString(),
                                        "customerId", wallet.customerId().toString(),
                                        "heldAmount", "300.00",
                                        "currency", "INR",
                                        "fundingAmount", "500.00",
                                        "fundingOpenedAt", topUp.createdAt().toString())));
    }

    /** A retry finds the hold and tells nobody again; a hold of nothing tells nobody at all. */
    @Test
    void aRetryOrAZeroHoldAnnouncesNothingMore() {
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));
        spend("200");
        Funding spentTopUp = testFundings.topUp(wallet, "100");
        spend("100");
        holdForDispute.hold("du_" + UuidV7.generate(), spentTopUp.id(), inr("100"));

        assertThat(disputes.events(wallet.id(), DisputeHoldPlaced.TYPE)).hasSize(1);
    }

    /** Spent it all: the hold still runs and is stored, with nothing moved. */
    @Test
    void aCustomerWhoSpentItAllGetsAZeroHold() {
        spend("500");

        DisputeHold hold = holdForDispute.hold(disputeId, topUp.id(), inr("500"));

        assertThat(hold.heldAmount()).isEqualTo(inr("0"));
        assertThat(hold.holdJournalEntryId()).isNull();
        assertThat(holds.find(disputeId)).contains(hold);
        assertThat(disputes.disputedBalance(wallet.id())).isEqualTo(inr("0"));
    }

    /**
     * The point of the zero row: a retry after new money arrived returns the first hold and does
     * not measure again, so money that arrived after the dispute stays spendable.
     */
    @Test
    void aRetryReturnsTheFirstHoldEvenAfterNewMoneyArrives() {
        spend("500");
        DisputeHold first = holdForDispute.hold(disputeId, topUp.id(), inr("500"));
        testFundings.topUp(wallet, "200");

        DisputeHold retried = holdForDispute.hold(disputeId, topUp.id(), inr("500"));

        assertThat(retried).isEqualTo(first);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("200"));
        assertThat(disputes.disputedBalance(wallet.id())).isEqualTo(inr("0"));
    }

    @Test
    void aRetryWithAnotherAmountOrTopUpIsAMismatch() {
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));
        Funding other = testFundings.topUp(wallet, "100");

        assertThatThrownBy(() -> holdForDispute.hold(disputeId, topUp.id(), inr("299")))
                .isInstanceOf(DisputeHoldMismatchException.class);
        assertThatThrownBy(() -> holdForDispute.hold(disputeId, other.id(), inr("100")))
                .isInstanceOf(DisputeHoldMismatchException.class);
        assertThat(disputes.disputedBalance(wallet.id())).isEqualTo(inr("300"));
    }

    /** One charge, one dispute: a second dispute id on the same top-up holds nothing more. */
    @Test
    void aSecondDisputeOnTheSameTopUpIsAMismatch() {
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));

        assertThatThrownBy(
                        () ->
                                holdForDispute.hold(
                                        "du_" + UuidV7.generate(), topUp.id(), inr("100")))
                .isInstanceOf(DisputeHoldMismatchException.class)
                .hasMessageContaining(disputeId);
        assertThat(disputes.disputedBalance(wallet.id())).isEqualTo(inr("300"));
    }

    /** The hold follows the money: a Funding that never completed has nothing to hold. */
    @Test
    void aFundingThatIsNotCompletedIsAMismatchAndNothingIsWritten() {
        Funding pending = testFundings.open(wallet, "100");

        assertThatThrownBy(() -> holdForDispute.hold(disputeId, pending.id(), inr("100")))
                .isInstanceOf(DisputeHoldMismatchException.class)
                .hasMessageContaining("PENDING");
        assertThat(holds.find(disputeId)).isEmpty();
    }

    @Test
    void disputingMoreThanWasFundedIsAMismatch() {
        assertThatThrownBy(() -> holdForDispute.hold(disputeId, topUp.id(), inr("500.01")))
                .isInstanceOf(DisputeHoldMismatchException.class);
        assertThat(holds.find(disputeId)).isEmpty();
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("500"));
    }

    @Test
    void anUnknownTopUpIsNotFound() {
        assertThatThrownBy(() -> holdForDispute.hold(disputeId, UuidV7.generate(), inr("1")))
                .isInstanceOf(FundingNotFoundException.class);
    }

    /** S-22.10 and the #54 build: the hold moves the Customer's own money, whatever the status. */
    @Test
    void holdsOnAFrozenOrClosedWallet() {
        Funding second = testFundings.topUp(wallet, "100");
        TestWallets.setStatus(wallet.id(), WalletStatus.FROZEN);
        holdForDispute.hold(disputeId, topUp.id(), inr("300"));
        TestWallets.setStatus(wallet.id(), WalletStatus.CLOSED);
        holdForDispute.hold("du_" + UuidV7.generate(), second.id(), inr("100"));

        assertThat(disputes.disputedBalance(wallet.id())).isEqualTo(inr("400"));
    }

    /**
     * Two first holds of one dispute at the same moment: the Wallet lock queues the second behind
     * the first, which then finds the row. One row, one movement.
     */
    @Test
    void twoFirstHoldsAtOnceHoldOnce() throws Exception {
        Supplier<DisputeHold> hold = () -> holdForDispute.hold(disputeId, topUp.id(), inr("300"));

        List<DisputeHold> results = TestBarriers.runAtOnce(List.of(hold, hold));

        assertThat(results.get(0)).isEqualTo(results.get(1));
        assertThat(dsl.fetchCount(DISPUTE_HOLD, DISPUTE_HOLD.DISPUTE_ID.eq(disputeId)))
                .isEqualTo(1);
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("200"));
        assertThat(disputes.disputedBalance(wallet.id())).isEqualTo(inr("300"));
    }

    /** Moves money out of the Main Balance to a new Wallet, as the Customer spending it. */
    private void spend(String amount) {
        Wallet payee = TestWallets.provision(provision, tx);
        assertThat(sendTransfer.send(wallet.customerId(), payee.handle(), inr(amount), null))
                .isInstanceOf(SendTransfer.Completed.class);
    }
}
