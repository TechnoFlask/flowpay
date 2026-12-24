package io.github.technoflask.flowpay.wallet.ledger.protocol;

import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * The broken invariant when a Wallet lacks one of its Customer Ledger Accounts: every Wallet gets
 * them all in the transaction that provisions it, so the caller passed an id that is not a
 * Wallet's.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class MissingLedgerAccount {

    /**
     * @param account the account as the message names it, e.g. "Main Balance"
     */
    static IllegalStateException of(UUID walletId, String account) {
        return new IllegalStateException("Wallet " + walletId + " has no " + account);
    }
}
