package io.github.technoflask.flowpay.wallet.ledger.usecase;

import io.github.technoflask.flowpay.wallet.ledger.domain.Currency;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccount;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.domain.Money;
import io.github.technoflask.flowpay.wallet.ledger.domain.Posting;
import io.github.technoflask.flowpay.wallet.ledger.persistence.JournalEntryRepository;
import io.github.technoflask.flowpay.wallet.ledger.persistence.LedgerAccountRepository;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The ledger's domain service (ADR-0006): the only code that changes a Ledger Account's balance.
 * Wallet, Funding and (from #36) Transfer use it; it never learns what they are.
 *
 * <p>A money movement is two calls in the caller's transaction:
 *
 * <ol>
 *   <li>{@link #lock} the accounts it touches, all at once. They are locked in ascending id order
 *       and read under the locks, so the balances it returns stay current until commit.
 *   <li>The caller checks its business rules against those balances (enough Main Balance, the
 *       Balance Cap) and, if one fails, records a Declined outcome without posting.
 *   <li>{@link #post} the Journal Entry: the Postings and the new balances.
 * </ol>
 *
 * The split is what lets a business rule decline under the same locks the posting uses, without the
 * ledger knowing the rule. The ledger keeps only its own invariants: an entry balances, every
 * account it touches was locked, and a Customer Ledger Account never goes negative. Breaking one of
 * them is a bug in the caller, so it throws and the transaction rolls back.
 *
 * <p>Both calls need an active transaction ({@code MANDATORY}): row locks end at commit, so a lock
 * taken outside one would be gone before the post.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class Ledger {

    /**
     * The lock wait when the caller has not set one (I-12.7). An idempotent request already has its
     * own; a money movement started elsewhere (an event handler) gets this one, so a stuck lock
     * never holds a pooled connection for long.
     */
    static final Duration DEFAULT_LOCK_TIMEOUT = Duration.ofSeconds(2);

    private final LedgerAccountRepository accounts;
    private final JournalEntryRepository journalEntries;

    /** The Wallet's Main Balance account id; empty if the Wallet does not exist. */
    @Transactional(readOnly = true)
    public Optional<UUID> mainBalanceId(UUID walletId) {
        return accounts.findMainBalance(walletId).map(LedgerAccount::id);
    }

    /** The Wallet's Main Balance as last committed, unlocked: for display, never for a check. */
    @Transactional(readOnly = true)
    public Optional<Money> mainBalance(UUID walletId) {
        return accounts.findMainBalance(walletId).map(LedgerAccount::balance);
    }

    /**
     * The System Ledger Account of a kind in a currency.
     *
     * @throws IllegalStateException if there is none: the migrations create one per kind and
     *     currency, so a missing one is a broken deployment
     */
    @Transactional(readOnly = true)
    public UUID systemAccountId(LedgerAccountKind kind, Currency currency) {
        return accounts.findSystemAccountId(kind, currency)
                .orElseThrow(
                        () -> new IllegalStateException("No " + kind + " account in " + currency));
    }

    /**
     * Locks the accounts in ascending id order and reads them under the locks. Take every account a
     * movement needs in this one call: locking more later could break the order and deadlock.
     *
     * @throws IllegalArgumentException if an account does not exist
     * @throws org.springframework.dao.DataAccessException with SQLSTATE {@code 55P03} if a lock is
     *     not granted within the lock timeout (a 503, ADR-0006)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public LockedLedgerAccounts lock(Collection<UUID> ids) {
        Set<UUID> wanted = new LinkedHashSet<>(ids);
        if (wanted.isEmpty()) {
            throw new IllegalArgumentException("Nothing to lock");
        }
        accounts.limitLockWaitUnlessSet(DEFAULT_LOCK_TIMEOUT);
        List<LedgerAccount> locked = accounts.lockInIdOrder(wanted);
        if (locked.size() != wanted.size()) {
            locked.forEach(account -> wanted.remove(account.id()));
            throw new IllegalArgumentException("No Ledger Account " + wanted);
        }
        return new LockedLedgerAccounts(locked);
    }

    /**
     * Posts the Journal Entry: its Postings, and each account's new balance.
     *
     * @return the accounts after the entry, in Posting order
     * @throws IllegalArgumentException if a Posting's account was not locked by {@link #lock}
     * @throws IllegalStateException if a Customer Ledger Account would go negative, or a balance
     *     changed since it was locked (the lock was not held: a bug)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<LedgerAccount> post(LockedLedgerAccounts locked, JournalEntry entry) {
        List<LedgerAccount> after = locked.apply(entry);
        journalEntries.insert(entry);
        for (int i = 0; i < after.size(); i++) {
            Posting posting = entry.postings().get(i);
            Money expected = after.get(i).balance();
            Money stored =
                    accounts.addToBalance(posting.ledgerAccountId(), posting.amount())
                            .orElseThrow(
                                    () ->
                                            new IllegalStateException(
                                                    "Ledger Account "
                                                            + posting.ledgerAccountId()
                                                            + " not found in "
                                                            + posting.amount().currency()
                                                            + " under its lock"));
            if (stored.compareTo(expected) != 0) {
                throw new IllegalStateException(
                        "Ledger Account "
                                + posting.ledgerAccountId()
                                + " changed since it was locked; is the lock held?");
            }
        }
        return after;
    }
}
