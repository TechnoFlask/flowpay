package io.github.technoflask.flowpay.wallet.limit.domain;

import io.github.technoflask.flowpay.money.Money;
import java.util.Objects;

/**
 * The Balance Cap and what takes it up, as its owner sees it: money the Wallet holds, and money
 * promised to it by top-ups in flight ({@link BalanceCapReservations}, S-18.3). Shown apart so the
 * app can say why the room left is smaller than the cap minus the balance.
 *
 * @param held what the Wallet holds across all its Customer Ledger Accounts
 * @param reserved what its Pending Fundings will bring in
 */
public record BalanceCapUse(Money limit, Money held, Money reserved) {

    public BalanceCapUse {
        Objects.requireNonNull(limit, "limit");
        Objects.requireNonNull(held, "held");
        Objects.requireNonNull(reserved, "reserved");
        if (held.currency() != limit.currency() || reserved.currency() != limit.currency()) {
            throw new IllegalArgumentException("A Limit and its use are in one currency");
        }
    }

    /**
     * How much more the Wallet can take in, never below zero: what the checks allow, since they
     * count the reservations too (a tier lowered under what a Wallet holds would otherwise show a
     * negative).
     */
    public Money remaining() {
        Money left = limit.minus(held).minus(reserved);
        return left.isNegative() ? Money.zero(limit.currency()) : left;
    }
}
