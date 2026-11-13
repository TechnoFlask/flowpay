package io.github.technoflask.flowpay.wallet.ledger.domain;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Ledger Accounts as they were read under their row locks ({@code SELECT … FOR UPDATE}, ADR-0006).
 * Only the Ledger builds one (an ArchUnit rule holds it); the balances here are current until the
 * transaction ends, so the caller's checks against them (enough Main Balance, the Balance Cap) hold
 * when it posts.
 */
public final class LockedLedgerAccounts {

    private final Map<UUID, LedgerAccount> accounts;

    /** Accounts in the order they were locked. */
    public LockedLedgerAccounts(Collection<LedgerAccount> accounts) {
        Map<UUID, LedgerAccount> byId = new LinkedHashMap<>();
        for (LedgerAccount account : accounts) {
            if (byId.put(account.id(), account) != null) {
                throw new IllegalArgumentException("Ledger Account " + account.id() + " twice");
            }
        }
        this.accounts = byId;
    }

    /**
     * Checks that every locked account holds this currency: a movement in one currency only touches
     * accounts in it. The API validates the currency first, so a failure here is a bug.
     *
     * @throws IllegalArgumentException naming the first account in another currency
     */
    public void requireCurrency(Currency currency) {
        for (LedgerAccount account : accounts.values()) {
            if (account.currency() != currency) {
                throw new IllegalArgumentException(
                        "Ledger Account "
                                + account.id()
                                + " holds "
                                + account.currency()
                                + ", not "
                                + currency);
            }
        }
    }

    /**
     * What the Wallet holds across its locked Customer Ledger Accounts: the figure the Balance Cap
     * is checked against. It is the Wallet's whole holding only if all its accounts were locked
     * ({@code Ledger.customerAccountIds}); the caller takes care of that.
     *
     * @return zero if none of the Wallet's accounts is locked
     */
    public Money heldBy(UUID walletId, Currency currency) {
        Objects.requireNonNull(walletId, "walletId");
        Money held = Money.zero(currency);
        for (LedgerAccount account : accounts.values()) {
            if (walletId.equals(account.walletId())) {
                held = held.plus(account.balance());
            }
        }
        return held;
    }

    /**
     * The account as it was read under its lock.
     *
     * @throws IllegalArgumentException if the account was not locked
     */
    public LedgerAccount get(UUID id) {
        LedgerAccount account = accounts.get(Objects.requireNonNull(id, "id"));
        if (account == null) {
            throw new IllegalArgumentException("Ledger Account " + id + " is not locked");
        }
        return account;
    }

    /**
     * The accounts after the Journal Entry, one per Posting, in the entry's Posting order. Nothing
     * is changed here: the Ledger writes the result.
     *
     * @throws IllegalArgumentException if a Posting's account was not locked, or is in another
     *     currency (the database's composite foreign key would also refuse it)
     * @throws IllegalStateException if a Customer Ledger Account would go negative
     */
    public List<LedgerAccount> apply(JournalEntry entry) {
        List<LedgerAccount> after = new ArrayList<>(entry.postings().size());
        for (Posting posting : entry.postings()) {
            LedgerAccount account = get(posting.ledgerAccountId());
            if (account.currency() != posting.amount().currency()) {
                throw new IllegalArgumentException(
                        "Ledger Account "
                                + account.id()
                                + " is "
                                + account.currency()
                                + ", not "
                                + posting.amount().currency());
            }
            after.add(account.post(posting));
        }
        return after;
    }
}
