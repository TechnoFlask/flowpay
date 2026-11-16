package io.github.technoflask.flowpay.wallet.wallet.usecase;

import io.github.technoflask.flowpay.contracts.kyc.KycVerified;
import io.github.technoflask.flowpay.contracts.wallet.WalletProvisioned;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventHandler;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccount;
import io.github.technoflask.flowpay.wallet.ledger.persistence.LedgerAccountRepository;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.wallet.domain.LimitTierName;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.LimitTierRepository;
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
 *
 * <p>The Wallet is OPEN, on the tier {@link LimitTierPolicy} picks, and gets its empty Main Balance
 * Ledger Account in the tier's currency in the same transaction (S-10.4), so no Wallet exists
 * without one.
 */
@Service
public class ProvisionWallet implements EventHandler<KycVerified> {

    static final int HANDLE_ATTEMPTS = 5;
    static final String AGGREGATE_TYPE = "wallet";

    private static final Logger log = LoggerFactory.getLogger(ProvisionWallet.class);

    private final WalletRepository wallets;
    private final LimitTierRepository limitTiers;
    private final LedgerAccountRepository ledgerAccounts;
    private final LimitTierPolicy tierPolicy;
    private final Outbox outbox;
    private final Supplier<Handle> handles;
    private final Clock clock;

    ProvisionWallet(
            WalletRepository wallets,
            LimitTierRepository limitTiers,
            LedgerAccountRepository ledgerAccounts,
            LimitTierPolicy tierPolicy,
            Outbox outbox,
            Supplier<Handle> handles,
            Clock clock) {
        this.wallets = wallets;
        this.limitTiers = limitTiers;
        this.ledgerAccounts = ledgerAccounts;
        this.tierPolicy = tierPolicy;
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
        provision(event.payload());
    }

    /**
     * Must run in a transaction: the Wallet, its Handle, its Main Balance and {@code
     * WalletProvisioned} commit together or not at all.
     *
     * @throws HandlesExhaustedException if every generated Handle was taken; the transaction rolls
     *     back and the event is retried
     * @throws IllegalStateException if the policy picks a tier {@code limit_tier} does not have (a
     *     bug or a missing migration); nothing is written and the event is retried
     */
    public Result provision(KycVerified verified) {
        UUID customerId = verified.customerId();
        // Postgres keeps microseconds: truncated, the returned Wallet equals the row.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        LimitTier tier = tier(tierPolicy.tierFor(verified));
        Wallet wallet = Wallet.provision(customerId, handles.get(), tier.name(), now);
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
        ledgerAccounts.insert(LedgerAccount.openMainBalance(wallet.id(), tier.currency(), now));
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

    private LimitTier tier(LimitTierName name) {
        return limitTiers
                .find(name)
                .orElseThrow(() -> new IllegalStateException("No Limit Tier " + name));
    }
}
