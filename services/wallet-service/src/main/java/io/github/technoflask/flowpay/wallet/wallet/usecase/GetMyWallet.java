package io.github.technoflask.flowpay.wallet.wallet.usecase;

import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The caller's own Wallet, found by the token's {@code sub} (ADR-0009, ADR-0010). */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GetMyWallet {

    private final WalletRepository wallets;

    /** Empty until KYC is Verified and the Wallet has been provisioned. */
    @Transactional(readOnly = true)
    public Optional<Wallet> handle(UUID customerId) {
        return wallets.findByCustomer(customerId);
    }
}
