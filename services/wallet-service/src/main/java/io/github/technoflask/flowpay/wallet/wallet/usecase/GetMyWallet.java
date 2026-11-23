package io.github.technoflask.flowpay.wallet.wallet.usecase;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.limit.domain.WalletLimits;
import io.github.technoflask.flowpay.wallet.limit.usecase.ReadWalletLimits;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The caller's own Wallet, its Main Balance and its Limits, found by the token's {@code sub}
 * (ADR-0009, ADR-0010). All are read in one read-only transaction, so they come from the same
 * moment's committed data as far as READ COMMITTED allows; the figures are for display, never for a
 * check.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GetMyWallet {

    private final WalletRepository wallets;
    private final Ledger ledger;
    private final ReadWalletLimits limits;

    /**
     * The Wallet as its owner sees it, with its Limits and how much of each is used.
     *
     * @param disputedBalance what disputes hold back from the Main Balance; zero when none do
     */
    public record MyWallet(
            Wallet wallet, Money mainBalance, Money disputedBalance, WalletLimits limits) {}

    /** Empty until KYC is Verified and the Wallet has been provisioned. */
    @Transactional(readOnly = true)
    public Optional<MyWallet> forCustomer(UUID customerId) {
        return wallets.findByCustomer(customerId).map(this::withBalanceAndLimits);
    }

    private MyWallet withBalanceAndLimits(Wallet wallet) {
        return new MyWallet(
                wallet,
                ledger.mainBalance(wallet.id()),
                ledger.disputedBalance(wallet.id()),
                limits.of(wallet.id(), wallet.limitTier()));
    }
}
