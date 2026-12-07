package io.github.technoflask.flowpay.wallet.transfer.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doAnswer;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestBarriers;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestLedger;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.ledger.protocol.PostToLedger;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Opposite Transfers between the same two Wallets, made to overlap for certain: every lock is held
 * {@value #HOLD_MS} ms before the Transfer goes on. If a Transfer took its two locks apart, or in
 * its own direction's order, these two would each hold one lock and wait for the other's: a
 * deadlock every time, not by chance. Taken together in id order, the second just queues.
 */
@SpringBootTest
class SendTransferLockOrderTest {

    private static final long HOLD_MS = 300;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @MockitoSpyBean private PostToLedger ledger;
    @Autowired private TestLedger testLedger;
    @Autowired private SendTransfer sendTransfer;
    @Autowired private TestFundings testFundings;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;

    @Test
    void oppositeTransfersHoldingTheirLocksQueueInsteadOfDeadlocking() throws Exception {
        Wallet asha = TestWallets.provision(provision, tx);
        Wallet ravi = TestWallets.provision(provision, tx);
        testFundings.fund(asha, "100");
        testFundings.fund(ravi, "100");
        // Stubbed inside a transaction: the call passes PostToLedger's own transaction advice
        // (MANDATORY) before it reaches Mockito.
        tx.executeWithoutResult(
                status ->
                        doAnswer(
                                        call -> {
                                            Object locked = call.callRealMethod();
                                            Thread.sleep(HOLD_MS);
                                            return locked;
                                        })
                                .when(ledger)
                                .lockWithWholeWallet(any(), anyCollection(), any()));

        List<SendTransfer.Result> results =
                TestBarriers.runAtOnce(List.of(() -> send(asha, ravi), () -> send(ravi, asha)));

        assertThat(results)
                .allSatisfy(r -> assertThat(r).isInstanceOf(SendTransfer.Completed.class));
        assertThat(testLedger.mainBalance(asha.id())).isEqualTo(inr("100"));
        assertThat(testLedger.mainBalance(ravi.id())).isEqualTo(inr("100"));
    }

    private SendTransfer.Result send(Wallet from, Wallet to) {
        return sendTransfer.send(from.customerId(), to.handle(), inr("10"), null);
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
