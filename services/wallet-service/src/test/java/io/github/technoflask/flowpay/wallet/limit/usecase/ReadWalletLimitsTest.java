package io.github.technoflask.flowpay.wallet.limit.usecase;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.MutableClock;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.usecase.CancelFunding;
import io.github.technoflask.flowpay.wallet.limit.domain.BalanceCapUse;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitUse;
import io.github.technoflask.flowpay.wallet.limit.domain.WalletLimits;
import io.github.technoflask.flowpay.wallet.transfer.usecase.SendTransfer;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What a Customer is shown of their Limits after money has moved: Completed Transfers in the window
 * count, and nothing else does (Funding, Declined Transfers, Transfers older than the window). What
 * the Wallet holds includes its Funding.
 */
@SpringBootTest
@Import(MutableClock.Config.class)
class ReadWalletLimitsTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private ReadWalletLimits limits;
    @Autowired private SendTransfer sendTransfer;
    @Autowired private TestFundings testFundings;
    @Autowired private CancelFunding cancelFunding;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;
    @Autowired private MutableClock clock;

    @BeforeEach
    void setUp() {
        clock.reset();
    }

    @Test
    void showsWhatWasSentAndReceivedAndWhatIsHeld() {
        Wallet asha = funded("10000");
        Wallet ravi = funded("500");
        completed(send(asha, ravi, "3000"));
        completed(send(ravi, asha, "200"));

        WalletLimits ashas = limitsOf(asha);

        assertThat(ashas.window()).isEqualTo(Duration.ofHours(24));
        assertThat(ashas.transferMaximum()).isEqualTo(inr("50000.00"));
        assertUse(ashas.outflow(), "100000.00", "3000.00", "97000.00");
        assertUse(ashas.inflow(), "200000.00", "200.00", "199800.00");
        assertCap(ashas.balanceCap(), "7200.00", "0.00", "192800.00");
    }

    /**
     * S-18.1 and S-18.3: a top-up in flight counts towards the Funding Limit and reserves Balance
     * Cap room before its money arrives; Declined and Cancelled ones count towards neither.
     */
    @Test
    void showsTheFundingLimitAndTheRoomReservedByTopUpsInFlight() {
        Wallet wallet = TestWallets.provision(provision, tx);
        testFundings.topUp(wallet, "20000");
        testFundings.open(wallet, "30000");
        testFundings.declined(wallet, "50000.01");
        cancelFunding.cancel(testFundings.open(wallet, "1000").id());

        WalletLimits shown = limitsOf(wallet);

        assertThat(shown.fundingMaximum()).isEqualTo(inr("50000.00"));
        assertUse(shown.funding(), "100000.00", "50000.00", "50000.00");
        assertCap(shown.balanceCap(), "20000.00", "30000.00", "150000.00");
    }

    @Test
    void topUpsLeaveTheFundingWindowAfterItsLength() {
        Wallet wallet = TestWallets.provision(provision, tx);
        testFundings.topUp(wallet, "20000");

        clock.advance(Duration.ofHours(24));

        assertUse(limitsOf(wallet).funding(), "100000.00", "0.00", "100000.00");
    }

    /**
     * Funding is bounded by the Balance Cap only: it fills what is held, never the Inflow Limit.
     */
    @Test
    void fundingCountsTowardsWhatIsHeldButNotTheInflowLimit() {
        Wallet wallet = funded("150000");

        WalletLimits shown = limitsOf(wallet);

        assertThat(shown.inflow().used()).isEqualTo(inr("0.00"));
        assertThat(shown.balanceCap().held()).isEqualTo(inr("150000.00"));
    }

    @Test
    void declinedTransfersCountOnNeitherSide() {
        Wallet sender = funded("1000");
        Wallet frozen = funded("1");
        TestWallets.setStatus(frozen.id(), WalletStatus.FROZEN);
        assertThat(send(sender, frozen, "500")).isInstanceOf(SendTransfer.Declined.class);

        assertThat(limitsOf(sender).outflow().used()).isEqualTo(inr("0.00"));
        assertThat(limitsOf(frozen).inflow().used()).isEqualTo(inr("0.00"));
    }

    /** Both directions leave the window at exactly its length, with room back in full. */
    @Test
    void transfersLeaveTheWindowAfterItsLength() {
        Wallet sender = funded("1000");
        Wallet recipient = TestWallets.provision(provision, tx);
        completed(send(sender, recipient, "400"));

        clock.advance(Duration.ofHours(24));

        assertUse(limitsOf(sender).outflow(), "100000.00", "0.00", "100000.00");
        assertUse(limitsOf(recipient).inflow(), "200000.00", "0.00", "200000.00");
    }

    private static void assertUse(LimitUse use, String limit, String used, String remaining) {
        assertThat(use.limit()).isEqualTo(inr(limit));
        assertThat(use.used()).isEqualTo(inr(used));
        assertThat(use.remaining()).isEqualTo(inr(remaining));
    }

    private static void assertCap(
            BalanceCapUse cap, String held, String reserved, String remaining) {
        assertThat(cap.limit()).isEqualTo(inr("200000.00"));
        assertThat(cap.held()).isEqualTo(inr(held));
        assertThat(cap.reserved()).isEqualTo(inr(reserved));
        assertThat(cap.remaining()).isEqualTo(inr(remaining));
    }

    private WalletLimits limitsOf(Wallet wallet) {
        return limits.of(wallet.id(), wallet.limitTier());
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
}
