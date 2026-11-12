package io.github.technoflask.flowpay.wallet.transfer.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.doAnswer;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundWallet;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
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

    @MockitoSpyBean private Ledger ledger;
    @Autowired private SendTransfer sendTransfer;
    @Autowired private FundWallet fundWallet;
    @Autowired private ProvisionWallet provision;
    @Autowired private TransactionTemplate tx;

    @Test
    void oppositeTransfersHoldingTheirLocksQueueInsteadOfDeadlocking() throws Exception {
        Wallet asha = TestWallets.provision(provision, tx);
        Wallet ravi = TestWallets.provision(provision, tx);
        fundWallet.fund(asha.customerId(), inr("100"));
        fundWallet.fund(ravi.customerId(), inr("100"));
        // Stubbed inside a transaction: the call passes Ledger's own transaction advice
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
                                .lock(anyCollection()));

        CyclicBarrier start = new CyclicBarrier(2);
        CompletableFuture<SendTransfer.Result> ashaToRavi =
                CompletableFuture.supplyAsync(() -> sendAfter(start, asha, ravi));
        CompletableFuture<SendTransfer.Result> raviToAsha =
                CompletableFuture.supplyAsync(() -> sendAfter(start, ravi, asha));
        CompletableFuture.allOf(ashaToRavi, raviToAsha).get(30, TimeUnit.SECONDS);

        assertThat(List.of(ashaToRavi.get(), raviToAsha.get()))
                .allSatisfy(r -> assertThat(r).isInstanceOf(SendTransfer.Completed.class));
        assertThat(ledger.mainBalance(asha.id())).isEqualTo(inr("100"));
        assertThat(ledger.mainBalance(ravi.id())).isEqualTo(inr("100"));
    }

    private SendTransfer.Result sendAfter(CyclicBarrier start, Wallet from, Wallet to) {
        try {
            start.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        return sendTransfer.send(from.customerId(), to.handle(), inr("10"), Optional.empty());
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
