package io.github.technoflask.flowpay.wallet.transfer.usecase;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_BALANCE_CAP_EXCEEDED;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_INFLOW_LIMIT_EXCEEDED;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_OUTFLOW_LIMIT_EXCEEDED;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_TRANSFER_MAXIMUM_EXCEEDED;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.MutableClock;
import io.github.technoflask.flowpay.wallet.TestDisputes;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The four Limits on a Transfer, one at a time, against the wallet database and the REGULAR tier
 * (Transfer Maximum ₹50,000, Outflow ₹1,00,000, Inflow ₹2,00,000, Balance Cap ₹2,00,000 over 24
 * hours). Each allows reaching the Limit exactly, declines a paisa over with the Limit's value, and
 * shows the sender only what is theirs to know. {@link SendTransferLimitsConcurrencyTest} checks
 * the same Limits under concurrent Transfers.
 */
@SpringBootTest
@Import(MutableClock.Config.class)
class SendTransferLimitsTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private SendTransfer sendTransfer;
    @Autowired private TestFundings testFundings;
    @Autowired private TestDisputes disputes;
    @Autowired private FundingRepository fundings;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;
    @Autowired private MutableClock clock;

    @BeforeEach
    void setUp() {
        clock.reset();
    }

    @Test
    void theTransferMaximumAllowsItsOwnAmountAndDeclinesMore() {
        Wallet sender = funded("60000");
        Wallet recipient = wallet();

        Transfer over = declined(send(sender, recipient, "50000.01"));
        assertThat(over.declineReason()).isEqualTo(WALLET_TRANSFER_MAXIMUM_EXCEEDED);
        assertThat(over.limitValue()).isEqualTo(inr("50000.00"));
        assertThat(over.senderDecline().orElseThrow())
                .isEqualTo(
                        new SenderDecline(
                                SenderDecline.Reason.WALLET_TRANSFER_MAXIMUM_EXCEEDED,
                                inr("50000.00")));

        assertThat(send(sender, recipient, "50000")).isInstanceOf(SendTransfer.Completed.class);
    }

    @Test
    void theOutflowLimitIsReachedExactlyThenDeclinesWithItsValue() {
        Wallet sender = funded("150000");
        completed(send(sender, wallet(), "50000"));
        completed(send(sender, wallet(), "50000"));

        Transfer over = declined(send(sender, wallet(), "0.01"));

        assertThat(over.declineReason()).isEqualTo(WALLET_OUTFLOW_LIMIT_EXCEEDED);
        assertThat(over.limitValue()).isEqualTo(inr("100000.00"));
        assertThat(over.senderDecline().orElseThrow().reason())
                .isEqualTo(SenderDecline.Reason.WALLET_OUTFLOW_LIMIT_EXCEEDED);
    }

    /**
     * The window is {@code (now − 24h, now]}: a Transfer still counts a second before it is 24
     * hours old, and stops counting at exactly 24 hours.
     */
    @Test
    void outflowRoomComesBackAsTransfersLeaveTheWindow() {
        Wallet sender = funded("150000");
        completed(send(sender, wallet(), "50000"));
        completed(send(sender, wallet(), "50000"));

        clock.advance(Duration.ofHours(24).minusSeconds(1));
        assertThat(declined(send(sender, wallet(), "0.01")).declineReason())
                .isEqualTo(WALLET_OUTFLOW_LIMIT_EXCEEDED);

        clock.advance(Duration.ofSeconds(1));
        completed(send(sender, wallet(), "0.01"));
    }

    @Test
    void declinedTransfersDoNotUseUpTheOutflowLimit() {
        Wallet sender = funded("100000");
        Wallet frozen = wallet();
        TestWallets.setStatus(frozen.id(), WalletStatus.FROZEN);
        declined(send(sender, frozen, "50000"));
        declined(send(sender, frozen, "50000"));

        completed(send(sender, wallet(), "50000"));
        completed(send(sender, wallet(), "50000"));
    }

    /**
     * The recipient has received ₹2,00,000 and spent some, so they are under their Balance Cap but
     * at their Inflow Limit: the Inflow Limit alone declines. The sender sees only that the
     * recipient cannot receive.
     */
    @Test
    void theInflowLimitDeclinesAndTheSenderLearnsOnlyThatTheRecipientCannotReceive() {
        Wallet recipient = wallet();
        Wallet first = funded("100000");
        Wallet second = funded("100000");
        for (Wallet sender : List.of(first, second)) {
            completed(send(sender, recipient, "50000"));
            completed(send(sender, recipient, "50000"));
        }
        completed(send(recipient, wallet(), "50000"));

        Transfer over = declined(send(funded("1"), recipient, "0.01"));

        assertThat(over.declineReason()).isEqualTo(WALLET_INFLOW_LIMIT_EXCEEDED);
        assertThat(over.limitValue()).isEqualTo(inr("200000.00"));
        assertRecipientSideIsHidden(over);
    }

    /** Funding is not a Transfer, so it fills the Balance Cap without touching the Inflow Limit. */
    @Test
    void theBalanceCapIsReachedExactlyThenDeclines() {
        Wallet recipient = funded("199999");
        Wallet sender = funded("10");

        Transfer over = declined(send(sender, recipient, "1.01"));
        assertThat(over.declineReason()).isEqualTo(WALLET_BALANCE_CAP_EXCEEDED);
        assertThat(over.limitValue()).isEqualTo(inr("200000.00"));
        assertRecipientSideIsHidden(over);

        completed(send(sender, recipient, "1"));
    }

    /**
     * S-18.3: a Pending Funding reserves its headroom, so a Transfer cannot take room an admitted
     * top-up is about to fill. Cancelling the Funding gives the room back.
     */
    @Test
    void theRecipientsPendingFundingsCountTowardsTheirBalanceCap() {
        Wallet recipient = funded("150000");
        Funding pending = testFundings.open(recipient, "49999");
        Wallet sender = funded("10");

        Transfer over = declined(send(sender, recipient, "1.01"));
        assertThat(over.declineReason()).isEqualTo(WALLET_BALANCE_CAP_EXCEEDED);
        completed(send(sender, recipient, "1"));

        fundings.settle(pending.cancel(Timestamps.now(clock)));
        completed(send(sender, recipient, "1.01"));
    }

    /**
     * Money a dispute holds back is still the Customer's, so it fills the Balance Cap like the Main
     * Balance does: moving it out of the Main Balance makes no new room.
     */
    @Test
    void theRecipientsDisputedMoneyCountsTowardsTheirBalanceCap() {
        Wallet recipient = funded("199999");
        disputes.hold(recipient.id(), inr("150000"));
        Wallet sender = funded("10");

        Transfer over = declined(send(sender, recipient, "1.01"));
        assertThat(over.declineReason()).isEqualTo(WALLET_BALANCE_CAP_EXCEEDED);
        assertThat(over.limitValue()).isEqualTo(inr("200000.00"));

        completed(send(sender, recipient, "1"));
    }

    private static void assertRecipientSideIsHidden(Transfer declined) {
        assertThat(declined.senderDecline().orElseThrow())
                .isEqualTo(
                        new SenderDecline(
                                SenderDecline.Reason.WALLET_RECIPIENT_CANNOT_RECEIVE, null));
    }

    private Wallet wallet() {
        return TestWallets.provision(provision, tx);
    }

    private Wallet funded(String amount) {
        return testFundings.funded(amount);
    }

    private SendTransfer.Result send(Wallet from, Wallet to, String amount) {
        return sendTransfer.send(from.customerId(), to.handle(), inr(amount), null);
    }

    private static void completed(SendTransfer.Result result) {
        assertThat(result).isInstanceOf(SendTransfer.Completed.class);
    }

    private static Transfer declined(SendTransfer.Result result) {
        assertThat(result).isInstanceOf(SendTransfer.Declined.class);
        return result.transfer();
    }
}
