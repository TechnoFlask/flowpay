package io.github.technoflask.flowpay.contracts.activities.wallet;

import java.util.Objects;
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

    /**
     * The Customer has no Wallet yet (KYC not Verified). The one decline code callers treat
     * differently: it is a state that clears by itself, not something wrong with the request, so
     * payment-service answers it like wallet-service's own 409 (row 0.30). Its single definition;
     * wallet-service's HTTP problem uses it too.
     */
    public static final String WALLET_NOT_PROVISIONED = "WALLET_NOT_PROVISIONED";

    public OpenFundingResult {
        Objects.requireNonNull(outcome, "outcome");
    }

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
