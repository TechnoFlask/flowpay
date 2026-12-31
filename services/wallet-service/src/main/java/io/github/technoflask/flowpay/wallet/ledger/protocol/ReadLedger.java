package io.github.technoflask.flowpay.wallet.ledger.protocol;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.domain.MonthTotals;
import io.github.technoflask.flowpay.wallet.ledger.persistence.LedgerAccountRepository;
import io.github.technoflask.flowpay.wallet.ledger.persistence.MonthTotalsQuery;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A Wallet's balances and month totals as last committed, unlocked: for display, never for a check.
 * A check reads balances under the locks {@link PostToLedger} takes, so they can't change before it
 * posts.
 */
@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class ReadLedger {

    private final LedgerAccountRepository accounts;
    private final MonthTotalsQuery monthTotals;

    /**
     * The Wallet's Main Balance.
     *
     * @throws IllegalStateException if it has none: every Wallet gets its Main Balance in the
     *     transaction that provisions it, so the caller passed an id that is not a Wallet's
     */
    public Money mainBalance(UUID walletId) {
        return accounts.findMainBalance(walletId)
                .orElseThrow(() -> MissingLedgerAccount.of(walletId, "Main Balance"))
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
                .orElseThrow(() -> MissingLedgerAccount.of(walletId, "Disputed account"))
                .balance();
    }

    /**
     * What the Wallet holds in the currency across all its Customer Ledger Accounts. A check uses
     * {@link LockedLedgerAccounts#heldBy} after {@link PostToLedger#lockWithWholeWallet} instead.
     */
    public Money held(UUID walletId, Currency currency) {
        return accounts.sumCustomerBalances(walletId, currency);
    }

    /** What moved in and out of the Wallet's Main Balance each month, newest first. */
    public List<MonthTotals> monthTotals(UUID walletId) {
        return monthTotals.ofMainBalance(walletId);
    }
}
