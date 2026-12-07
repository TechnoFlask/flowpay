package io.github.technoflask.flowpay.wallet.ledger.protocol;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccount;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.domain.Posting;
import io.github.technoflask.flowpay.wallet.ledger.persistence.JournalEntryRepository;
import io.github.technoflask.flowpay.wallet.ledger.persistence.LedgerAccountRepository;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Posts money movements to the ledger (ADR-0006): the only code that changes a Ledger Account's
 * balance. Transfers, Fundings and dispute holds use it; it never learns what they are.
 *
 * <p>A money movement is these steps, in order, in the caller's transaction:
 *
 * <ol>
 *   <li>Find the accounts it touches: {@link #mainBalanceId}, {@link #systemAccountId}.
 *   <li>{@link #lock} them, all at once, or {@link #lockWithWholeWallet} when it needs everything
 *       one Wallet holds. They are locked in ascending id order and read under the locks, so the
 *       balances returned stay current until commit.
 *   <li>The caller checks its business rules against those balances (enough Main Balance, a limit
 *       on what a Wallet holds) and, if one fails, records a Declined outcome without posting.
 *   <li>{@link #post} the Journal Entry: the Postings and the new balances.
 * </ol>
 *
 * The split is what lets a business rule decline under the same locks the posting uses, without the
 * ledger knowing the rule. The ledger keeps only its own invariants: an entry balances, every
 * account it touches was locked, in the movement's currency, and a Customer Ledger Account never
 * goes negative. Breaking one of them is a bug in the caller, so it throws and the transaction
 * rolls back.
 *
 * <p>Every step needs an active transaction ({@code MANDATORY}): row locks end at commit, so a lock
 * taken outside one would be gone before the post.
 */
@Service
@Transactional(propagation = Propagation.MANDATORY)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class PostToLedger {

    /**
     * The lock wait when the caller has not set one. An idempotent request already has its own; a
     * money movement started elsewhere (an event handler) gets this one, so a stuck lock never
     * holds a pooled connection for long.
     */
    static final Duration DEFAULT_LOCK_TIMEOUT = Duration.ofSeconds(2);

    private final LedgerAccountRepository accounts;
    private final JournalEntryRepository journalEntries;

    /**
     * The id of the Wallet's Main Balance account, to {@link #lock} it.
     *
     * @throws IllegalStateException if it has none: every Wallet gets its Main Balance in the
     *     transaction that provisions it, so the caller passed an id that is not a Wallet's
     */
    public UUID mainBalanceId(UUID walletId) {
        return accounts.findMainBalance(walletId)
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Wallet " + walletId + " has no Main Balance"))
                .id();
    }

    /**
     * The System Ledger Account of a kind in a currency.
     *
     * @throws IllegalArgumentException if the kind is a Customer kind: those belong to a Wallet
     * @throws IllegalStateException if there is none: the migrations create one per kind and
     *     currency, so a missing one is a broken deployment
     */
    public UUID systemAccountId(LedgerAccountKind kind, Currency currency) {
        if (kind.isCustomer()) {
            throw new IllegalArgumentException(kind + " is not a System kind");
        }
        return accounts.findSystemAccountId(kind, currency)
                .orElseThrow(
                        () -> new IllegalStateException("No " + kind + " account in " + currency));
    }

    /**
     * Locks the accounts in ascending id order and reads them under the locks. Take every account a
     * movement needs in this one call: locking more later could break the order and deadlock.
     *
     * @param currency the movement's currency, which every account must hold
     * @throws IllegalArgumentException if an account does not exist or holds another currency
     * @throws org.springframework.dao.DataAccessException with SQLSTATE {@code 55P03} if a lock is
     *     not granted within the lock timeout (a 503, ADR-0006)
     */
    public LockedLedgerAccounts lock(Collection<UUID> ids, Currency currency) {
        return new LockedLedgerAccounts(
                lockInIdOrder(new LinkedHashSet<>(ids)), Set.of(), currency);
    }

    /**
     * Locks every Customer Ledger Account of the Wallet together with the other accounts, in the
     * one ascending-id call, so the result can say what the Wallet holds ({@link
     * LockedLedgerAccounts#heldBy}). A movement that adds money to a Wallet needs this: money can
     * land in any of its accounts, so a limit on the sum must see all of them unchanged.
     *
     * <p>The Wallet's account ids are read before the lock, then again under it. If an account
     * appeared in between, the sum would miss it, so the call refuses rather than understate it.
     *
     * @param others the movement's other accounts (the counterparty's, a System account)
     * @throws IllegalStateException if the Wallet has no Customer Ledger Account, or gained one
     *     while it was being locked
     * @throws IllegalArgumentException as {@link #lock}
     */
    public LockedLedgerAccounts lockWithWholeWallet(
            UUID walletId, Collection<UUID> others, Currency currency) {
        List<UUID> walletAccounts = accounts.findCustomerAccountIds(walletId);
        if (walletAccounts.isEmpty()) {
            throw new IllegalStateException("Wallet " + walletId + " has no Ledger Account");
        }
        Set<UUID> wanted = new LinkedHashSet<>(walletAccounts);
        wanted.addAll(others);
        List<LedgerAccount> locked = lockInIdOrder(wanted);
        if (!wanted.containsAll(accounts.findCustomerAccountIds(walletId))) {
            throw new IllegalStateException(
                    "Wallet " + walletId + " gained a Ledger Account while it was being locked");
        }
        return new LockedLedgerAccounts(locked, Set.of(walletId), currency);
    }

    /** Locks exactly these accounts and reads them; refuses a missing one. */
    private List<LedgerAccount> lockInIdOrder(Set<UUID> wanted) {
        if (wanted.isEmpty()) {
            throw new IllegalArgumentException("Nothing to lock");
        }
        accounts.limitLockWaitUnlessSet(DEFAULT_LOCK_TIMEOUT);
        List<LedgerAccount> locked = accounts.lockInIdOrder(wanted);
        if (locked.size() != wanted.size()) {
            Set<UUID> missing = new LinkedHashSet<>(wanted);
            locked.forEach(account -> missing.remove(account.id()));
            throw new IllegalArgumentException("No Ledger Account " + missing);
        }
        return locked;
    }

    /**
     * Posts the Journal Entry: its Postings, and each account's new balance.
     *
     * @throws IllegalArgumentException if a Posting's account was not locked by {@link #lock}
     * @throws IllegalStateException if a Customer Ledger Account would go negative, or a balance
     *     changed since it was locked (the lock was not held: a bug)
     */
    public void post(LockedLedgerAccounts locked, JournalEntry entry) {
        // apply returns one account per Posting, in Posting order: pair them by position.
        List<LedgerAccount> after = locked.apply(entry);
        journalEntries.insert(entry);
        for (int i = 0; i < after.size(); i++) {
            writeBalance(entry.postings().get(i), after.get(i).balance());
        }
    }

    /**
     * Adds the Posting to its account's stored balance and checks the result is the balance the
     * locked snapshot computed. A difference means someone changed the row without the lock.
     */
    private void writeBalance(Posting posting, Money expected) {
        UUID accountId = posting.ledgerAccountId();
        Money stored =
                accounts.addToBalance(accountId, posting.amount())
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Ledger Account "
                                                        + accountId
                                                        + " vanished under its lock"));
        if (stored.compareTo(expected) != 0) {
            throw new IllegalStateException(
                    "Ledger Account "
                            + accountId
                            + " changed since it was locked; is the lock held?");
        }
    }
}
