package io.github.technoflask.flowpay.contracts.activities.wallet;

import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Result of {@code FundWallet} v1. A {@code DECLINED} result is what triggers the top-up's
 * compensation, a refund (ADR-0013).
 *
 * @param outcome whether the money reached the Main Balance
 * @param declineCode why it didn't, a {@code WALLET_} code; set only when {@code outcome} is {@code
 *     DECLINED}. Callers treat an unknown code as a generic decline.
 */
public record FundWalletResult(Outcome outcome, @Nullable String declineCode) {

    public FundWalletResult {
        Objects.requireNonNull(outcome, "outcome");
    }

    public enum Outcome {
        COMPLETED,
        DECLINED
    }

    public static FundWalletResult completed() {
        return new FundWalletResult(Outcome.COMPLETED, null);
    }

    public static FundWalletResult declined(String declineCode) {
        return new FundWalletResult(Outcome.DECLINED, declineCode);
    }
}
