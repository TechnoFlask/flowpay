package io.github.technoflask.flowpay.wallet.transfer.usecase;

import static io.github.technoflask.flowpay.wallet.TestBarriers.runAtOnce;
import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.funding.usecase.OpenFunding;
import io.github.technoflask.flowpay.wallet.limit.domain.WalletLimits;
import io.github.technoflask.flowpay.wallet.limit.usecase.ReadWalletLimits;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Concurrent Transfers can't jointly go over the Outflow or Inflow Limit. Each Transfer sums the
 * window only after it holds the locks, and under READ COMMITTED that sum sees every Transfer that
 * committed while it waited; a sum read before the lock, or a decision time taken before it, would
 * let more through than the Limit allows.
 *
 * <p>Eight at once, under the connection pool (10), so each holds a connection while it waits.
 */
@SpringBootTest
class SendTransferLimitsConcurrencyTest {

    private static final int AT_ONCE = 8;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private SendTransfer sendTransfer;
    @Autowired private TestFundings testFundings;
    @Autowired private FundingRepository fundings;
    @Autowired private ReadWalletLimits limits;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;

    /** ₹5,000 of Outflow left and plenty of money: exactly five ₹1,000 Transfers go through. */
    @Test
    void concurrentTransfersOutOfOneWalletStopExactlyAtTheOutflowLimit() throws Exception {
        Wallet sender = funded("200000");
        completed(send(sender, wallet(), "50000"));
        completed(send(sender, wallet(), "45000"));
        List<Supplier<SendTransfer.Result>> sends = new ArrayList<>();
        for (int i = 0; i < AT_ONCE; i++) {
            Wallet to = wallet();
            sends.add(() -> send(sender, to, "1000"));
        }

        List<SendTransfer.Result> results = runAtOnce(sends);

        assertOutcomes(
                results, 5, TransferDeclineReason.WALLET_OUTFLOW_LIMIT_EXCEEDED, "100000.00");
        assertThat(limitsOf(sender).outflow().used()).isEqualTo(inr("100000.00"));
    }

    /**
     * The recipient has ₹5,000 of Inflow left and room under the Balance Cap: exactly five of eight
     * ₹1,000 Transfers from different senders go through.
     */
    @Test
    void concurrentTransfersIntoOneWalletStopExactlyAtTheInflowLimit() throws Exception {
        Wallet recipient = wallet();
        Wallet first = funded("100000");
        completed(send(first, recipient, "50000"));
        completed(send(first, recipient, "50000"));
        Wallet second = funded("95000");
        completed(send(second, recipient, "50000"));
        completed(send(second, recipient, "45000"));
        // Spend some, so only the Inflow Limit can stop the next Transfers, not the Balance Cap.
        completed(send(recipient, wallet(), "50000"));
        List<Supplier<SendTransfer.Result>> sends = new ArrayList<>();
        for (int i = 0; i < AT_ONCE; i++) {
            Wallet from = funded("1000");
            sends.add(() -> send(from, recipient, "1000"));
        }

        List<SendTransfer.Result> results = runAtOnce(sends);

        assertOutcomes(results, 5, TransferDeclineReason.WALLET_INFLOW_LIMIT_EXCEEDED, "200000.00");
        assertThat(limitsOf(recipient).inflow().used()).isEqualTo(inr("200000.00"));
    }

    /**
     * ₹5,000 under the Balance Cap, then Transfers and Open Fundings into the Wallet at once: both
     * lock the whole Wallet, and a Pending Funding reserves its headroom (S-18.3), so between them
     * exactly five of the eight ₹1,000 movements are let in.
     */
    @Test
    void transfersAndFundingsIntoOneWalletStopExactlyAtTheBalanceCap() throws Exception {
        Wallet recipient = funded("195000");
        List<Supplier<Boolean>> moves = new ArrayList<>();
        for (int i = 0; i < AT_ONCE / 2; i++) {
            Wallet from = funded("1000");
            moves.add(() -> send(from, recipient, "1000") instanceof SendTransfer.Completed);
            moves.add(
                    () ->
                            testFundings.attemptOpen(recipient, "1000")
                                    instanceof OpenFunding.Opened);
        }

        List<Boolean> movedIn = runAtOnce(moves);

        assertThat(movedIn).filteredOn(Boolean::booleanValue).hasSize(5);
        Money held = limitsOf(recipient).balanceCap().used();
        assertThat(held.plus(fundings.pendingTotal(recipient.id(), Currency.INR)))
                .isEqualTo(inr("200000.00"));
    }

    private static void assertOutcomes(
            List<SendTransfer.Result> results,
            int completed,
            TransferDeclineReason reason,
            String limitValue) {
        assertThat(results).filteredOn(SendTransfer.Completed.class::isInstance).hasSize(completed);
        assertThat(results)
                .filteredOn(SendTransfer.Declined.class::isInstance)
                .hasSize(results.size() - completed)
                .allSatisfy(
                        r -> {
                            assertThat(r.transfer().declineReason()).isEqualTo(reason);
                            assertThat(r.transfer().limitValue()).isEqualTo(inr(limitValue));
                        });
    }

    private WalletLimits limitsOf(Wallet wallet) {
        return limits.of(wallet.id(), wallet.limitTier());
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
}
