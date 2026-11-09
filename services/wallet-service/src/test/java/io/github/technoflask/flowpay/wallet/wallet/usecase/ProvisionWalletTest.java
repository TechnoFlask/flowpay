package io.github.technoflask.flowpay.wallet.wallet.usecase;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Handle.HANDLE;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Outbox.OUTBOX;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Wallet.WALLET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import io.github.technoflask.flowpay.contracts.wallet.WalletProvisioned;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.OutboxRecord;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ThreadLocalRandom;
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
 * {@link ProvisionWallet} against the wallet database, in a transaction as the inbox gives it. The
 * Handles come from a script, so a collision can be forced. Customers are random per test.
 */
@SpringBootTest
class ProvisionWalletTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private WalletRepository wallets;
    @Autowired private Outbox outbox;
    @Autowired private Supplier<Handle> generator;
    @Autowired private Clock clock;
    @Autowired private TransactionTemplate tx;
    @Autowired private DSLContext dsl;
    @Autowired private ObjectMapper json;

    private final Deque<Handle> script = new ArrayDeque<>();
    private ProvisionWallet provision;

    @BeforeEach
    void setUp() {
        // The script first, then the real generator once it runs out.
        provision =
                new ProvisionWallet(
                        wallets,
                        outbox,
                        () -> script.isEmpty() ? generator.get() : script.pop(),
                        clock);
    }

    private ProvisionWallet.Result provision(UUID customer) {
        return tx.execute(status -> provision.provision(customer));
    }

    @Test
    void provisionsAWalletWithAHandleAndAnnouncesIt() {
        UUID customer = UUID.randomUUID();
        Handle handle = uniqueHandle();
        script.add(handle);

        ProvisionWallet.Result result = provision(customer);

        assertThat(result).isInstanceOf(ProvisionWallet.Provisioned.class);
        Wallet wallet = ((ProvisionWallet.Provisioned) result).wallet();
        assertThat(wallet.handle()).isEqualTo(handle);
        assertThat(wallets.findByCustomer(customer)).contains(wallet);

        List<OutboxRecord> events = events(wallet.id());
        assertThat(events)
                .singleElement()
                .satisfies(
                        e -> {
                            assertThat(e.getAggregateType()).isEqualTo("wallet");
                            assertThat(e.getType()).isEqualTo(WalletProvisioned.TYPE);
                            assertThat(e.getEventVersion()).isEqualTo((short) 1);
                        });
        assertThat(json.readTree(events.getFirst().getPayload().data()))
                .isEqualTo(
                        json.valueToTree(
                                Map.of(
                                        "walletId", wallet.id().toString(),
                                        "customerId", customer.toString(),
                                        "handle", handle.value())));
    }

    /** A second KycVerified for the Customer (another application, a re-drive) changes nothing. */
    @Test
    void aCustomerWhoHasAWalletGetsNoSecond() {
        UUID customer = UUID.randomUUID();
        provision(customer);

        assertThat(provision(customer)).isInstanceOf(ProvisionWallet.AlreadyProvisioned.class);

        assertThat(walletCount(customer)).isEqualTo(1);
        UUID walletId = wallets.findByCustomer(customer).orElseThrow().id();
        assertThat(events(walletId)).hasSize(1);
        assertThat(handleCount(walletId)).isEqualTo(1);
    }

    @Test
    void aTakenHandleIsRegenerated() {
        Handle taken = uniqueHandle();
        script.add(taken);
        provision(UUID.randomUUID());

        UUID customer = UUID.randomUUID();
        Handle free = uniqueHandle();
        script.add(taken);
        script.add(free);
        ProvisionWallet.Result result = provision(customer);

        assertThat(((ProvisionWallet.Provisioned) result).wallet().handle()).isEqualTo(free);
        assertThat(wallets.findByCustomer(customer).orElseThrow().handle()).isEqualTo(free);
    }

    /** Five taken Handles in a row: the whole provisioning rolls back, so a retry starts clean. */
    @Test
    void fiveTakenHandlesRollBackAndThrow() {
        Handle taken = uniqueHandle();
        script.add(taken);
        provision(UUID.randomUUID());

        UUID customer = UUID.randomUUID();
        for (int i = 0; i < ProvisionWallet.HANDLE_ATTEMPTS; i++) {
            script.add(taken);
        }
        assertThatExceptionOfType(HandlesExhaustedException.class)
                .isThrownBy(() -> provision(customer));

        assertThat(walletCount(customer)).isZero();
        assertThat(script).isEmpty();
    }

    /**
     * Two deliveries race (a rebalance, two application ids): the second insert waits on {@code
     * uq_wallet_customer} for the first to commit, then finds the Wallet there.
     */
    @Test
    void concurrentProvisioningForOneCustomerMakesOneWallet() throws Exception {
        UUID customer = UUID.randomUUID();
        ProvisionWallet real = new ProvisionWallet(wallets, outbox, generator, clock);
        CyclicBarrier start = new CyclicBarrier(2);
        Supplier<ProvisionWallet.Result> race =
                () ->
                        tx.execute(
                                status -> {
                                    try {
                                        start.await();
                                    } catch (Exception e) {
                                        throw new IllegalStateException(e);
                                    }
                                    return real.provision(customer);
                                });

        CompletableFuture<ProvisionWallet.Result> first = CompletableFuture.supplyAsync(race);
        CompletableFuture<ProvisionWallet.Result> second = CompletableFuture.supplyAsync(race);

        assertThat(List.of(first.get(), second.get()))
                .extracting(r -> r.getClass().getSimpleName())
                .containsExactlyInAnyOrder("Provisioned", "AlreadyProvisioned");
        assertThat(walletCount(customer)).isEqualTo(1);
        assertThat(events(wallets.findByCustomer(customer).orElseThrow().id())).hasSize(1);
    }

    /** Handles outlive a test, so a scripted one must be new. */
    private static Handle uniqueHandle() {
        return new Handle(
                "test.h%d@flowpay".formatted(ThreadLocalRandom.current().nextLong(1L << 40)));
    }

    private int walletCount(UUID customer) {
        return dsl.fetchCount(WALLET, WALLET.CUSTOMER_ID.eq(customer));
    }

    private int handleCount(UUID walletId) {
        return dsl.fetchCount(HANDLE, HANDLE.WALLET_ID.eq(walletId));
    }

    private List<OutboxRecord> events(UUID walletId) {
        return dsl.selectFrom(OUTBOX).where(OUTBOX.AGGREGATE_ID.eq(walletId)).fetch();
    }
}
