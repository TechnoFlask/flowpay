package io.github.technoflask.flowpay.wallet.ledger.domain;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A single balance in the ledger (ADR-0006). A Customer Ledger Account belongs to a Wallet; a
 * System one to nobody. {@code balance} is the stored sum of the account's Postings, and its
 * currency is the account's.
 *
 * <p>The constructor holds the same rules as {@code ledger_account}'s CHECKs, so a malformed
 * account fails in Java before it reaches the database. ({@link Money} holds the scale rule.)
 *
 * @param walletId the owning Wallet; null exactly for a System kind
 */
public record LedgerAccount(
        UUID id, LedgerAccountKind kind, UUID walletId, Money balance, Instant createdAt) {

    public LedgerAccount {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(balance, "balance");
        Objects.requireNonNull(createdAt, "createdAt");
        // ck_ledger_account_owner
        if (kind.isCustomer() && walletId == null) {
            throw new IllegalArgumentException(kind + " needs a Wallet");
        }
        if (!kind.isCustomer() && walletId != null) {
            throw new IllegalArgumentException(kind + " has no Wallet");
        }
        // ck_ledger_account_non_negative
        if (kind.isCustomer() && balance.isNegative()) {
            throw new IllegalArgumentException("A Customer Ledger Account never goes negative");
        }
    }

    /** A Wallet's new, empty Main Balance; it has its identity before it is saved (ADR-0005). */
    public static LedgerAccount openMainBalance(UUID walletId, Currency currency, Instant now) {
        return openEmpty(LedgerAccountKind.MAIN_BALANCE, walletId, currency, now);
    }

    /** A Wallet's new, empty Disputed account, opened beside its Main Balance. */
    public static LedgerAccount openDisputed(UUID walletId, Currency currency, Instant now) {
        return openEmpty(LedgerAccountKind.DISPUTED, walletId, currency, now);
    }

    private static LedgerAccount openEmpty(
            LedgerAccountKind kind, UUID walletId, Currency currency, Instant now) {
        return new LedgerAccount(
                UuidV7.generate(),
                kind,
                Objects.requireNonNull(walletId, "walletId"),
                Money.zero(currency),
                now);
    }

    public Currency currency() {
        return balance.currency();
    }

    /**
     * This account after the Posting.
     *
     * @throws IllegalArgumentException if the Posting is for another account or currency
     * @throws IllegalStateException if it would take a Customer Ledger Account below zero: the
     *     caller checks that first and Declines, so getting here is a bug
     */
    public LedgerAccount post(Posting posting) {
        if (!posting.ledgerAccountId().equals(id)) {
            throw new IllegalArgumentException(
                    "Posting for " + posting.ledgerAccountId() + " applied to " + id);
        }
        Money after = balance.plus(posting.amount());
        if (kind.isCustomer() && after.isNegative()) {
            throw new IllegalStateException(
                    "Posting would take Customer Ledger Account " + id + " below zero");
        }
        return new LedgerAccount(id, kind, walletId, after, createdAt);
    }
}
