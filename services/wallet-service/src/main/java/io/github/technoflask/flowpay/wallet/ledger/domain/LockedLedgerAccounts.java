package io.github.technoflask.flowpay.wallet.ledger.domain;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Ledger Accounts as they were read under their row locks ({@code SELECT … FOR UPDATE}, ADR-0006).
 * Only the Ledger builds one (an ArchUnit rule holds it); the balances here are current until the
 * transaction ends, so the caller's checks against them (enough Main Balance, a limit on what a
 * Wallet holds) hold when it posts.
 *
 * <p>It also knows which Wallets had <em>every</em> Customer Ledger Account locked, so it can
 * answer what such a Wallet holds and refuse to answer for any other: a partial sum would be too
 * low and a check against it would pass when it shouldn't.
 */
public final class LockedLedgerAccounts {

    private final Map<UUID, LedgerAccount> accounts;
    private final Set<UUID> wholeWallets;

    /** Accounts in the order they were locked; no Wallet is known to be locked whole. */
    public LockedLedgerAccounts(Collection<LedgerAccount> accounts) {
        // Not this(…): ArchUnit counts a delegating call as building one outside the Ledger.
        this.accounts = byId(accounts);
        this.wholeWallets = Set.of();
    }

    /**
     * @param accounts in the order they were locked
     * @param wholeWallets the Wallets whose Customer Ledger Accounts are all among {@code accounts}
     */
    public LockedLedgerAccounts(Collection<LedgerAccount> accounts, Set<UUID> wholeWallets) {
        this.accounts = byId(accounts);
        this.wholeWallets = Set.copyOf(wholeWallets);
    }

    private static Map<UUID, LedgerAccount> byId(Collection<LedgerAccount> accounts) {
        Map<UUID, LedgerAccount> byId = new LinkedHashMap<>();
        for (LedgerAccount account : accounts) {
            if (byId.put(account.id(), account) != null) {
                throw new IllegalArgumentException("Ledger Account " + account.id() + " twice");
            }
        }
        return byId;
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
     * What the Wallet holds: the sum of all its Customer Ledger Accounts, as locked.
     *
     * @throws IllegalStateException unless the Wallet was locked whole ({@code
     *     Ledger.lockWithWholeWallet}): a sum over only some of its accounts would understate it
     */
    public Money heldBy(UUID walletId, Currency currency) {
        Objects.requireNonNull(walletId, "walletId");
        if (!wholeWallets.contains(walletId)) {
            throw new IllegalStateException(
                    "Wallet " + walletId + " was not locked whole, so what it holds is unknown");
        }
        Money held = Money.zero(currency);
        for (LedgerAccount account : accounts.values()) {
            if (walletId.equals(account.walletId())) {
                held = held.plus(account.balance());
            }
        }
        return held;
    }

    /**
     * The Wallet's locked Main Balance.
     *
     * @throws IllegalArgumentException if it was not locked
     */
    public LedgerAccount mainBalanceOf(UUID walletId) {
        return customerAccountOf(walletId, LedgerAccountKind.MAIN_BALANCE);
    }

    /**
     * The Wallet's locked Disputed account.
     *
     * @throws IllegalArgumentException if it was not locked
     */
    public LedgerAccount disputedOf(UUID walletId) {
        return customerAccountOf(walletId, LedgerAccountKind.DISPUTED);
    }

    /** A Wallet has one Customer Ledger Account of each kind. */
    private LedgerAccount customerAccountOf(UUID walletId, LedgerAccountKind kind) {
        Objects.requireNonNull(walletId, "walletId");
        for (LedgerAccount account : accounts.values()) {
            if (walletId.equals(account.walletId()) && account.kind() == kind) {
                return account;
            }
        }
        throw new IllegalArgumentException("Wallet " + walletId + "'s " + kind + " is not locked");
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
