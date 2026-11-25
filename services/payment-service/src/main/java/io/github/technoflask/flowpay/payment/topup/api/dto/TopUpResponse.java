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
 *     PAID}, {@code FUNDED} or {@code CANCELLED}
 * @param refusalReason for a Refused Top-up, wallet-service's code ({@code WALLET_…}); else null
 * @param failureCode for a Failed Top-up, {@value #FAILURE_CODE} (S-20.6); else null
 * @param clientSecret for Stripe's Payment Element, while the Top-up awaits payment; else null.
 *     Shown only to the owner and never stored by FlowPay (S-19.8)
 */
public record TopUpResponse(
        UUID id,
        Amount amount,
        String state,
        @Nullable String refusalReason,
        @Nullable String failureCode,
        @Nullable String clientSecret,
        Instant createdAt,
        Instant updatedAt) {

    /**
     * The one code for a Failed Top-up, whatever the cause (always ours): here and in the POST's
     * problem.
     */
    public static final String FAILURE_CODE = "PAYMENT_TOP_UP_FAILED";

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
                topUp.state().name(),
                topUp.refusalReason(),
                topUp.state() == TopUpState.FAILED ? FAILURE_CODE : null,
                clientSecret,
                topUp.createdAt(),
                topUp.updatedAt());
    }
}
