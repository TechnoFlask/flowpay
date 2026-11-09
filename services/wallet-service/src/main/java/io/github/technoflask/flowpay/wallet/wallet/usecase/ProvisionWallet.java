package io.github.technoflask.flowpay.wallet.wallet.usecase;

import io.github.technoflask.flowpay.contracts.kyc.KycVerified;
import io.github.technoflask.flowpay.contracts.wallet.WalletProvisioned;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventHandler;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Provisions a Verified Customer's Wallet when {@code KycVerified} arrives (#11, ADR-0003).
 *
 * <p>Runs inside the inbox transaction, so a redelivered event is skipped before it gets here. The
 * Wallet insert covers the rest: a second {@code KycVerified} for the same Customer (another
 * application id, a concurrent delivery) finds the Wallet there and changes nothing. A taken Handle
 * is regenerated, up to {@value #HANDLE_ATTEMPTS} attempts in all, in the same transaction.
 */
@Service
public class ProvisionWallet implements EventHandler<KycVerified> {

    static final int HANDLE_ATTEMPTS = 5;
    static final String AGGREGATE_TYPE = "wallet";

    private static final Logger log = LoggerFactory.getLogger(ProvisionWallet.class);

    private final WalletRepository wallets;
    private final Outbox outbox;
    private final Supplier<Handle> handles;
    private final Clock clock;

    ProvisionWallet(
            WalletRepository wallets, Outbox outbox, Supplier<Handle> handles, Clock clock) {
        this.wallets = wallets;
        this.outbox = outbox;
        this.handles = handles;
        this.clock = clock;
    }

    public sealed interface Result {}

    public record Provisioned(Wallet wallet) implements Result {}

    /** The Customer already had a Wallet; nothing was written. */
    public record AlreadyProvisioned() implements Result {}

    @Override
    public void handle(ConsumedEvent<KycVerified> event) {
        provision(event.payload().customerId());
    }

    /**
     * Must run in a transaction: the Wallet, its Handle and {@code WalletProvisioned} commit
     * together or not at all.
     *
     * @throws HandlesExhaustedException if every generated Handle was taken; the transaction rolls
     *     back and the event is retried
     */
    public Result provision(UUID customerId) {
        // Postgres keeps microseconds: truncated, the returned Wallet equals the row.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        Wallet wallet = Wallet.provision(customerId, handles.get(), now);
        if (!wallets.insertIfNoneForCustomer(wallet)) {
            log.info("Customer {} already has a Wallet; nothing to provision", customerId);
            return new AlreadyProvisioned();
        }
        for (int attempt = 1; !wallets.claimHandle(wallet); attempt++) {
            if (attempt == HANDLE_ATTEMPTS) {
                throw new HandlesExhaustedException(HANDLE_ATTEMPTS);
            }
            wallet = wallet.withHandle(handles.get());
        }
        outbox.append(
                new OutboxEvent(
                        AGGREGATE_TYPE,
                        wallet.id(),
                        WalletProvisioned.TYPE,
                        WalletProvisioned.VERSION,
                        new WalletProvisioned(
                                wallet.id(), wallet.customerId(), wallet.handle().value())));
        log.info("Provisioned Wallet {} for Customer {}", wallet.id(), customerId);
        return new Provisioned(wallet);
    }
}
