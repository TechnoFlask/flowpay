package io.github.technoflask.flowpay.wallet.ledger.protocol;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.persistence.LedgerAccountRepository;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A Wallet's balances as last committed, unlocked: for display, never for a check. A check reads
 * balances under the locks {@link PostToLedger} takes, so they can't change before it posts.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReadLedger {

    private final LedgerAccountRepository accounts;

    /**
     * The Wallet's Main Balance.
     *
     * @throws IllegalStateException if it has none: every Wallet gets its Main Balance in the
     *     transaction that provisions it, so the caller passed an id that is not a Wallet's
     */
    public Money mainBalance(UUID walletId) {
        return accounts.findMainBalance(walletId)
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Wallet " + walletId + " has no Main Balance"))
                .balance();
    }

    /**
     * What disputes hold back in the Wallet (its Disputed account).
     *
     * @throws IllegalStateException if it has none: every Wallet gets its Disputed account in the
     *     transaction that provisions it
     */
    public Money disputedBalance(UUID walletId) {
        return accounts.findDisputed(walletId)
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Wallet " + walletId + " has no Disputed account"))
                .balance();
    }

    /**
     * What the Wallet holds in the currency across all its Customer Ledger Accounts. A check uses
     * {@link LockedLedgerAccounts#heldBy} after {@link PostToLedger#lockWithWholeWallet} instead.
     */
    public Money held(UUID walletId, Currency currency) {
        return accounts.sumCustomerBalances(walletId, currency);
    }
}
