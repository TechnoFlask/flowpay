package io.github.technoflask.flowpay.wallet.wallet.usecase;

import io.github.technoflask.flowpay.wallet.ledger.domain.Money;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The caller's own Wallet and its Main Balance, found by the token's {@code sub} (ADR-0009,
 * ADR-0010). Both are read in one read-only transaction, so they come from the same moment's
 * committed data as far as READ COMMITTED allows; the balance is for display, never for a check.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GetMyWallet {

    private final WalletRepository wallets;
    private final Ledger ledger;

    /** The Wallet as its owner sees it. #37 adds the Limits and how much of each is used. */
    public record MyWallet(Wallet wallet, Money mainBalance) {}

    /** Empty until KYC is Verified and the Wallet has been provisioned. */
    @Transactional(readOnly = true)
    public Optional<MyWallet> handle(UUID customerId) {
        return wallets.findByCustomer(customerId)
                .map(
                        wallet ->
                                new MyWallet(
                                        wallet,
                                        ledger.mainBalance(wallet.id())
                                                .orElseThrow(
                                                        () ->
                                                                new IllegalStateException(
                                                                        "Wallet "
                                                                                + wallet.id()
                                                                                + " has no Main"
                                                                                + " Balance"))));
    }
}
