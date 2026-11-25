package io.github.technoflask.flowpay.wallet.limit.domain;

import io.github.technoflask.flowpay.money.Money;
import java.util.Objects;

/**
 * One windowed Limit and how much of it is taken, as its owner sees it: what moved in the Limit
 * Window (Outflow, Inflow, Funding). The Balance Cap has its own shape, {@link BalanceCapUse}.
 */
public record LimitUse(Money limit, Money used) {

    public LimitUse {
        Objects.requireNonNull(limit, "limit");
        Objects.requireNonNull(used, "used");
        if (limit.currency() != used.currency()) {
            throw new IllegalArgumentException("A Limit and its use are in one currency");
        }
    }

    /**
     * How much more fits under the Limit, never below zero: a migration may lower a tier under what
     * a Wallet has already used, and "−₹500 left" would mean nothing.
     */
    public Money remaining() {
        Money left = limit.minus(used);
        return left.isNegative() ? Money.zero(limit.currency()) : left;
    }
}
