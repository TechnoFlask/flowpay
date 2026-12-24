package io.github.technoflask.flowpay.wallet.wallet.usecase;

import io.github.technoflask.flowpay.contracts.events.kyc.KycVerified;
import io.github.technoflask.flowpay.contracts.events.wallet.WalletProvisioned;
import io.github.technoflask.flowpay.platform.events.ConsumedEvent;
import io.github.technoflask.flowpay.platform.events.EventHandler;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.ledger.protocol.OpenLedgerAccounts;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.protocol.FindLimitTier;
import io.github.technoflask.flowpay.wallet.shared.outbox.WalletAggregate;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import io.github.technoflask.flowpay.wallet.wallet.policy.ChooseLimitTier;
import io.github.technoflask.flowpay.wallet.wallet.usecase.exception.HandlesExhaustedException;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Provisions a Verified Customer's Wallet when {@code KycVerified} arrives (#11, ADR-0003).
 *
 * <p>Runs inside the inbox transaction, so a redelivered event is skipped before it gets here. The
 * Wallet insert covers the rest: a second {@code KycVerified} for the same Customer (another
 * application id, a concurrent delivery) finds the Wallet there and changes nothing. A taken Handle
 * is regenerated, up to {@value #HANDLE_ATTEMPTS} attempts in all, in the same transaction.
 *
 * <p>The Wallet is OPEN, on the tier {@link ChooseLimitTier} picks, and gets its empty Main Balance
 * and Disputed account in the tier's currency in the same transaction, so no Wallet exists without
 * them.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class ProvisionWallet implements EventHandler<KycVerified> {

    static final int HANDLE_ATTEMPTS = 5;

    private final WalletRepository wallets;
    private final FindLimitTier limitTiers;
    private final OpenLedgerAccounts ledgerAccounts;
    private final ChooseLimitTier chooseTier;
    private final Outbox outbox;
    private final Supplier<Handle> handles;
    private final Clock clock;

    public sealed interface Result {}

    public record Provisioned(Wallet wallet) implements Result {}

    /** The Customer already had a Wallet; nothing was written. */
    public record AlreadyProvisioned() implements Result {}

    @Override
    public void handle(ConsumedEvent<KycVerified> event) {
        provision(event.payload());
    }

    /**
     * Runs in the caller's transaction ({@code MANDATORY}): the Wallet, its Handle, its Main
     * Balance and Disputed account, and {@code WalletProvisioned} commit together or not at all.
     *
     * @throws HandlesExhaustedException if every generated Handle was taken; the transaction rolls
     *     back and the event is retried
     * @throws IllegalStateException if the policy picks a tier {@code limit_tier} does not have (a
     *     bug or a missing migration); nothing is written and the event is retried
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Result provision(KycVerified verified) {
        UUID customerId = verified.customerId();
        Instant now = Timestamps.now(clock);
        LimitTier tier = limitTiers.named(chooseTier.forVerified(verified));
        Wallet wallet = Wallet.provision(customerId, handles.get(), tier.name(), now);
        if (!wallets.insertIfNoneForCustomer(wallet)) {
            log.info("Customer {} already has a Wallet; nothing to provision", customerId);
            return new AlreadyProvisioned();
        }
        wallet = claimAHandle(wallet);
        // The Disputed account is opened now, not at the first dispute: lockWithWholeWallet refuses
        // a Wallet that gains an account while it is being locked.
        ledgerAccounts.forWallet(wallet.id(), tier.currency(), now);
        outbox.append(provisionedEvent(wallet));
        log.info("Provisioned Wallet {} for Customer {}", wallet.id(), customerId);
        return new Provisioned(wallet);
    }

    /**
     * Claims the Wallet's Handle, generating another while it is taken.
     *
     * @return the Wallet with the Handle it now owns
     * @throws HandlesExhaustedException after {@value #HANDLE_ATTEMPTS} taken Handles
     */
    private Wallet claimAHandle(Wallet wallet) {
        for (int attempt = 1; !wallets.claimHandle(wallet); attempt++) {
            if (attempt == HANDLE_ATTEMPTS) {
                throw new HandlesExhaustedException(HANDLE_ATTEMPTS);
            }
            wallet = wallet.withHandle(handles.get());
        }
        return wallet;
    }

    private static OutboxEvent provisionedEvent(Wallet wallet) {
        WalletProvisioned payload =
                new WalletProvisioned(wallet.id(), wallet.customerId(), wallet.handle().value());
        return new OutboxEvent(
                WalletAggregate.TYPE,
                wallet.id(),
                WalletProvisioned.TYPE,
                WalletProvisioned.VERSION,
                payload);
    }
}
