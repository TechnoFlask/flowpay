package io.github.technoflask.flowpay.contracts.activities.wallet;

import org.jspecify.annotations.Nullable;

/**
 * Result of {@code OpenFunding} v1.
 *
 * @param outcome whether a PENDING Funding now exists for the top-up
 * @param declineCode why it was refused, a {@code WALLET_} code such as {@code
 *     WALLET_BALANCE_CAP_EXCEEDED}; set only when {@code outcome} is {@code DECLINED}. Callers
 *     treat an unknown code as a generic decline.
 */
public record OpenFundingResult(Outcome outcome, @Nullable String declineCode) {

    public enum Outcome {
        OPENED,
        DECLINED
    }

    public static OpenFundingResult opened() {
        return new OpenFundingResult(Outcome.OPENED, null);
    }

    public static OpenFundingResult declined(String declineCode) {
        return new OpenFundingResult(Outcome.DECLINED, declineCode);
    }
}
