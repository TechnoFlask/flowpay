package io.github.technoflask.flowpay.wallet.ledger.domain;

import io.github.technoflask.flowpay.platform.ids.UuidV7;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * A single balance in the ledger (ADR-0006). A Customer Ledger Account belongs to a Wallet; a
 * System one to nobody. {@code balance} is the stored sum of the account's Postings.
 *
 * <p>The constructor holds the same rules as {@code ledger_account}'s CHECKs, so a malformed
 * account fails in Java before it reaches the database.
 *
 * @param walletId the owning Wallet; null exactly for a System kind
 */
public record LedgerAccount(
        UUID id,
        LedgerAccountKind kind,
        UUID walletId,
        Currency currency,
        BigDecimal balance,
        Instant createdAt) {

    public LedgerAccount {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(currency, "currency");
        Objects.requireNonNull(balance, "balance");
        Objects.requireNonNull(createdAt, "createdAt");
        // ck_ledger_account_owner
        if (kind.isCustomer() != (walletId != null)) {
            throw new IllegalArgumentException(
                    kind + (kind.isCustomer() ? " needs a Wallet" : " has no Wallet"));
        }
        // ck_ledger_account_balance_scale
        if (!currency.fits(balance)) {
            throw new IllegalArgumentException(
                    "A " + currency + " balance has at most " + currency.scale() + " decimals");
        }
        // ck_ledger_account_non_negative
        if (kind.isCustomer() && balance.signum() < 0) {
            throw new IllegalArgumentException("A Customer Ledger Account never goes negative");
        }
    }

    /** A Wallet's new, empty Main Balance; it has its identity before it is saved (ADR-0005). */
    public static LedgerAccount openMainBalance(UUID walletId, Currency currency, Instant now) {
        return new LedgerAccount(
                UuidV7.generate(),
                LedgerAccountKind.MAIN_BALANCE,
                Objects.requireNonNull(walletId, "walletId"),
                currency,
                BigDecimal.ZERO,
                now);
    }
}
