package io.github.technoflask.flowpay.wallet.ledger.protocol;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccount;
import io.github.technoflask.flowpay.wallet.ledger.persistence.LedgerAccountRepository;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Opens a new Wallet's Customer Ledger Accounts. Runs in the transaction that inserts the Wallet
 * ({@code MANDATORY}), so a Wallet never exists without them.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class OpenLedgerAccounts {

    private final LedgerAccountRepository accounts;

    /**
     * Opens the Wallet's empty Main Balance and Disputed account.
     *
     * @throws org.springframework.dao.DataIntegrityViolationException if the Wallet already has
     *     them: the caller opens them only after inserting the Wallet itself, so that is a bug
     */
    public void forWallet(UUID walletId, Currency currency, Instant now) {
        accounts.insert(LedgerAccount.openMainBalance(walletId, currency, now));
        accounts.insert(LedgerAccount.openDisputed(walletId, currency, now));
    }
}
