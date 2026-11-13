package io.github.technoflask.flowpay.wallet.funding.usecase;

import static io.github.technoflask.flowpay.wallet.TestBarriers.runAtOnce;
import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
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
 * The Balance Cap on Funding (REGULAR: ₹2,00,000): reaching it exactly is allowed, a paisa more is
 * a Declined Funding with the cap's value, and concurrent Fundings never jointly go over it.
 */
@SpringBootTest
class FundWalletBalanceCapTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private FundWallet fundWallet;
    @Autowired private Ledger ledger;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;

    @Test
    void fundingUpToTheBalanceCapIsAllowedAndAPaisaMoreIsDeclined() {
        Wallet wallet = TestWallets.provision(provision, tx);
        assertThat(fund(wallet, "200000")).isInstanceOf(FundWallet.Completed.class);

        FundWallet.Result over = fund(wallet, "0.01");

        assertThat(over).isInstanceOf(FundWallet.Declined.class);
        Funding declined = over.funding();
        assertThat(declined.declineReason())
                .isEqualTo(FundingDeclineReason.WALLET_BALANCE_CAP_EXCEEDED);
        assertThat(declined.limitValue()).isEqualTo(inr("200000.00"));
        assertThat(ledger.mainBalance(wallet.id())).isEqualTo(inr("200000.00"));
    }

    /** ₹5,000 of room: exactly five of eight ₹1,000 Fundings go through. */
    @Test
    void concurrentFundingsStopExactlyAtTheBalanceCap() throws Exception {
        Wallet wallet = TestWallets.provision(provision, tx);
        assertThat(fund(wallet, "195000")).isInstanceOf(FundWallet.Completed.class);
        List<Supplier<FundWallet.Result>> fundings = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            fundings.add(() -> fund(wallet, "1000"));
        }

        List<FundWallet.Result> results = runAtOnce(fundings);

        assertThat(results).filteredOn(FundWallet.Completed.class::isInstance).hasSize(5);
        assertThat(results).filteredOn(FundWallet.Declined.class::isInstance).hasSize(3);
        assertThat(ledger.held(wallet.id(), inr("0").currency())).isEqualTo(inr("200000.00"));
    }

    private FundWallet.Result fund(Wallet wallet, String amount) {
        return fundWallet.fund(wallet.customerId(), inr(amount));
    }
}
