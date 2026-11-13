package io.github.technoflask.flowpay.wallet.limit.domain;

import io.github.technoflask.flowpay.money.Money;
import java.time.Duration;
import java.util.Objects;

/**
 * A Wallet's four Limits and how much of each is used, for its owner to see. A snapshot read
 * without locks: right for display, never for a decision.
 *
 * @param window the rolling Limit Window that {@code outflow} and {@code inflow} are measured over
 * @param transferMaximum the largest single Transfer; it has no "used"
 * @param balanceCap {@code used} is what the Wallet holds across all its Customer Ledger Accounts
 */
public record WalletLimits(
        Duration window,
        Money transferMaximum,
        LimitUse outflow,
        LimitUse inflow,
        LimitUse balanceCap) {

    public WalletLimits {
        Objects.requireNonNull(window, "window");
        Objects.requireNonNull(transferMaximum, "transferMaximum");
        Objects.requireNonNull(outflow, "outflow");
        Objects.requireNonNull(inflow, "inflow");
        Objects.requireNonNull(balanceCap, "balanceCap");
    }
}
