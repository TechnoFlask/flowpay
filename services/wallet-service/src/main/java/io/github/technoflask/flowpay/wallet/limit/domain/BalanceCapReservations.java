package io.github.technoflask.flowpay.wallet.limit.domain;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.util.UUID;

/**
 * Money promised to a Wallet that it does not hold yet: Balance Cap headroom that is reserved
 * (S-18.3). A Wallet's Balance Cap bounds what it holds plus what it has been promised, so an
 * incoming Transfer cannot take headroom an admitted top-up is about to fill.
 *
 * <p>Limit states what it needs; Funding, which owns the promises, answers (the same rule as {@link
 * WindowTotals}, I-15.9), so Limit and Transfer never see Funding's table or statuses.
 *
 * <p>Contract for implementations: no Limit Window (a promise counts until it settles, however
 * old); count nothing already held (that is in the Ledger); return zero, not empty, when nothing
 * counts.
 *
 * <p><b>Safe for a decision only after the Wallet's Ledger Accounts are all locked</b> ({@code
 * PostToLedger.lockWithWholeWallet}): every new promise is made under that lock, so none can appear
 * until this transaction ends. A promise that settles meanwhile can only shrink the sum, so a
 * decision on it is at worst conservative.
 */
public interface BalanceCapReservations {

    /** The Wallet's reserved Balance Cap headroom, in {@code currency}. */
    Money reservedFor(UUID walletId, Currency currency);
}
