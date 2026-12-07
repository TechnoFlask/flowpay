package io.github.technoflask.flowpay.wallet.wallet.protocol;

import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * How the other features reach a Wallet. Everything they need is a read; only the wallet feature
 * writes one. Wallets are never deleted, so a Wallet found once is there for good.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class FindWallet {

    private final WalletRepository wallets;

    /**
     * The Customer's Wallet, for a money movement they start.
     *
     * @throws WalletNotProvisionedException if they have none yet
     */
    public Wallet provisionedFor(UUID customerId) {
        return wallets.findByCustomer(customerId).orElseThrow(WalletNotProvisionedException::new);
    }

    /** The Customer's Wallet; empty until KYC is Verified and the Wallet has been provisioned. */
    public Optional<Wallet> ofCustomer(UUID customerId) {
        return wallets.findByCustomer(customerId);
    }

    /**
     * The Wallet by id, for an id the caller already holds (a Funding's, a dispute hold's).
     *
     * @throws IllegalStateException if there is none: the id came from a row that references it
     */
    public Wallet byId(UUID walletId) {
        return wallets.find(walletId)
                .orElseThrow(() -> new IllegalStateException("No Wallet " + walletId));
    }

    /** The Wallet whose current Handle this is; a retired Handle finds nothing. */
    public Optional<Wallet> byCurrentHandle(Handle handle) {
        return wallets.findByCurrentHandle(handle);
    }

    /**
     * The Wallet's status as last committed. A money movement reads it after locking the Wallet's
     * Ledger Accounts, so it is at least as fresh as the locks.
     *
     * @throws IllegalStateException if the Wallet does not exist: the caller found it earlier in
     *     the same transaction
     */
    public WalletStatus statusOf(UUID walletId) {
        return wallets.statusOf(walletId)
                .orElseThrow(() -> new IllegalStateException("No Wallet " + walletId));
    }
}
