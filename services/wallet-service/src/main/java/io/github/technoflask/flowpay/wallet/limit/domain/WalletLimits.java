package io.github.technoflask.flowpay.wallet.limit.domain;

import io.github.technoflask.flowpay.money.Money;
import java.time.Duration;
import java.util.Objects;

/**
 * A Wallet's Limits and how much of each is used, for its owner to see. A snapshot read without
 * locks: right for display, never for a decision.
 *
 * @param window the rolling Limit Window that {@code outflow}, {@code inflow} and {@code funding}
 *     are measured over
 * @param transferMaximum the largest single Transfer; it has no "used"
 * @param fundingMaximum the largest single top-up; it has no "used"
 * @param funding top-ups opened in the window, Pending ones included (S-18.1)
 * @param balanceCap what the Wallet holds, and what its top-ups in flight have reserved
 */
public record WalletLimits(
        Duration window,
        Money transferMaximum,
        LimitUse outflow,
        LimitUse inflow,
        Money fundingMaximum,
        LimitUse funding,
        BalanceCapUse balanceCap) {

    public WalletLimits {
        Objects.requireNonNull(window, "window");
        Objects.requireNonNull(transferMaximum, "transferMaximum");
        Objects.requireNonNull(outflow, "outflow");
        Objects.requireNonNull(inflow, "inflow");
        Objects.requireNonNull(fundingMaximum, "fundingMaximum");
        Objects.requireNonNull(funding, "funding");
        Objects.requireNonNull(balanceCap, "balanceCap");
    }
}
