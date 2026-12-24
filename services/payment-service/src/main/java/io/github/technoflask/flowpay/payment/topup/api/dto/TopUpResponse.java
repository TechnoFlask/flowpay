package io.github.technoflask.flowpay.payment.topup.api.dto;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A Top-up, as its owner sees it: the card side of the story. What happened in the Wallet is the
 * Funding's, at wallet-service's {@code GET /v1/fundings/{id}}, under the same id (S-16.7).
 *
 * @param state {@code CREATED}, {@code REFUSED}, {@code FAILED}, {@code AWAITING_PAYMENT}, {@code
 *     PAID}, {@code FUNDED}, {@code CANCELLED}, {@code REFUNDING}, {@code REFUNDED}, {@code
 *     REFUND_FAILED}, {@code REFUNDED_MANUALLY}, {@code DISPUTED} or {@code REFUND_NEEDS_ATTENTION}
 * @param walletDeclineReason why the Wallet wasn't funded: wallet-service's code ({@code WALLET_…})
 *     when it said no, before the charge (REFUSED) or after it (the refund states); {@code
 *     PAYMENT_FUNDING_FAILED} when funding it broke on our side after the charge; else null
 * @param failureCode our code when we failed the Customer: {@value #FAILURE_CODE} for a Failed
 *     Top-up (S-20.6), {@value #REFUND_FAILURE_CODE} for a refund that failed or is held for an
 *     operator, meaning "your money is with us; contact support" (S-21.3, S-21.14); else null
 * @param clientSecret for Stripe's Payment Element, while the Top-up awaits payment; else null.
 *     Shown only to the owner and never stored by FlowPay (S-19.8)
 */
public record TopUpResponse(
        UUID id,
        Amount amount,
        String state,
        @Nullable String walletDeclineReason,
        @Nullable String failureCode,
        @Nullable String clientSecret,
        Instant createdAt,
        Instant updatedAt) {

    /**
     * The one code for a Failed Top-up, whatever the cause (always ours): here and in the POST's
     * problem.
     */
    public static final String FAILURE_CODE = "PAYMENT_TOP_UP_FAILED";

    /**
     * A refund that failed: the Customer's money is in our Stripe balance until a human pays it
     * back. Stripe's own reason stays in the alert, never here (S-21.3).
     */
    public static final String REFUND_FAILURE_CODE = "PAYMENT_REFUND_FAILED";

    /** The API's money shape (ADR-0004): {@code {"amount": "500.00", "currency": "INR"}}. */
    public record Amount(String amount, String currency) {

        public static Amount of(Money money) {
            return new Amount(money.toPlainString(), money.currency().name());
        }
    }

    public static TopUpResponse of(TopUp topUp, @Nullable String clientSecret) {
        return new TopUpResponse(
                topUp.id(),
                Amount.of(topUp.amount()),
                state(topUp.state()),
                topUp.walletDeclineReason(),
                failureCode(topUp.state()),
                clientSecret,
                topUp.createdAt(),
                topUp.updatedAt());
    }

    /** Written out, so renaming a state in the code never changes the API. */
    private static String state(TopUpState state) {
        return switch (state) {
            case CREATED -> "CREATED";
            case REFUSED -> "REFUSED";
            case FAILED -> "FAILED";
            case AWAITING_PAYMENT -> "AWAITING_PAYMENT";
            case CANCELLED -> "CANCELLED";
            case PAID -> "PAID";
            case FUNDED -> "FUNDED";
            case REFUNDING -> "REFUNDING";
            case REFUND_NEEDS_ATTENTION -> "REFUND_NEEDS_ATTENTION";
            case DISPUTED -> "DISPUTED";
            case REFUNDED -> "REFUNDED";
            case REFUND_FAILED -> "REFUND_FAILED";
            case REFUNDED_MANUALLY -> "REFUNDED_MANUALLY";
        };
    }

    private static @Nullable String failureCode(TopUpState state) {
        return switch (state) {
            case FAILED -> FAILURE_CODE;
            case REFUND_FAILED, REFUND_NEEDS_ATTENTION -> REFUND_FAILURE_CODE;
            default -> null;
        };
    }
}
