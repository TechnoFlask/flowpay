package io.github.technoflask.flowpay.wallet.wallet.api.dto;

import io.github.technoflask.flowpay.wallet.limit.domain.BalanceCapUse;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitUse;
import io.github.technoflask.flowpay.wallet.limit.domain.WalletLimits;
import io.github.technoflask.flowpay.wallet.shared.api.MoneyResponse;

/**
 * The caller's Limits as {@code GET /v1/wallets/me} returns them, under {@code limits}.
 *
 * @param window the rolling Limit Window that {@code outflow}, {@code inflow} and {@code funding}
 *     are measured over, as an ISO-8601 duration ({@code PT24H}); it never resets at midnight
 * @param transferMaximum the largest single Transfer
 * @param fundingMaximum the largest single top-up
 * @param funding top-ups opened in the window; {@code used} counts ones still in flight, since each
 *     holds its place until it settles
 * @param balanceCap {@code held} is what the Wallet holds across its Main Balance and Disputed
 *     account, {@code reserved} what its top-ups in flight will bring in
 */
public record LimitsResponse(
        String window,
        MoneyResponse transferMaximum,
        WindowedLimit outflow,
        WindowedLimit inflow,
        MoneyResponse fundingMaximum,
        WindowedLimit funding,
        HeldLimit balanceCap) {

    /**
     * A Limit measured over the window.
     *
     * @param remaining how much more fits in the window now; never below zero
     */
    public record WindowedLimit(MoneyResponse limit, MoneyResponse used, MoneyResponse remaining) {

        static WindowedLimit of(LimitUse use) {
            return new WindowedLimit(
                    MoneyResponse.of(use.limit()),
                    MoneyResponse.of(use.used()),
                    MoneyResponse.of(use.remaining()));
        }
    }

    /**
     * The Balance Cap against what the Wallet holds. Its own shape, not {@link WindowedLimit}, on
     * purpose: {@code held} is a standing amount, not something used up over a window, and a client
     * reading {@code used} would think it resets.
     *
     * @param reserved what top-ups in flight will bring in: room already promised to them
     * @param remaining how much more the Wallet can take in: {@code limit − held − reserved}, never
     *     below zero
     */
    public record HeldLimit(
            MoneyResponse limit,
            MoneyResponse held,
            MoneyResponse reserved,
            MoneyResponse remaining) {

        static HeldLimit of(BalanceCapUse use) {
            return new HeldLimit(
                    MoneyResponse.of(use.limit()),
                    MoneyResponse.of(use.held()),
                    MoneyResponse.of(use.reserved()),
                    MoneyResponse.of(use.remaining()));
        }
    }

    public static LimitsResponse of(WalletLimits limits) {
        return new LimitsResponse(
                limits.window().toString(),
                MoneyResponse.of(limits.transferMaximum()),
                WindowedLimit.of(limits.outflow()),
                WindowedLimit.of(limits.inflow()),
                MoneyResponse.of(limits.fundingMaximum()),
                WindowedLimit.of(limits.funding()),
                HeldLimit.of(limits.balanceCap()));
    }
}
