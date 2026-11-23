package io.github.technoflask.flowpay.wallet.wallet.usecase;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.dispute.usecase.HoldForDispute;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.GetMyWallet.MyWallet;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/** The Wallet as its owner sees it: what a dispute holds is shown apart from the Main Balance. */
@SpringBootTest
class GetMyWalletTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private GetMyWallet getMyWallet;
    @Autowired private HoldForDispute holdForDispute;
    @Autowired private TestFundings testFundings;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;

    @Test
    void showsWhatADisputeHoldsApartFromTheMainBalance() {
        Wallet wallet = TestWallets.provision(provision, tx);
        Funding topUp = testFundings.topUp(wallet, "500");
        holdForDispute.hold("du_" + UuidV7.generate(), topUp.id(), inr("300"));

        MyWallet mine = getMyWallet.forCustomer(wallet.customerId()).orElseThrow();

        assertThat(mine.mainBalance()).isEqualTo(inr("200"));
        assertThat(mine.disputedBalance()).isEqualTo(inr("300"));
    }
}
