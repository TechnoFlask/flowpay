package io.github.technoflask.flowpay.wallet.funding.api.dto;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.shared.api.MoneyResponse;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A Funding, as its Wallet's owner sees it: what happened in the Wallet. Whether the card was
 * charged or refunded is the Top-up's story, at payment-service's {@code GET /v1/top-ups/{id}}.
 * Data only: the app writes the wording.
 *
 * @param id the Funding's id, which is its top-up id
 * @param status {@code PENDING} (the top-up is in flight), {@code COMPLETED} (the money is in the
 *     Main Balance), {@code DECLINED} or {@code CANCELLED} (no money moved)
 * @param declineReason for a Declined Funding: {@code WALLET_NOT_OPEN}, {@code
 *     WALLET_FUNDING_MAXIMUM_EXCEEDED}, {@code WALLET_FUNDING_LIMIT_EXCEEDED} or {@code
 *     WALLET_BALANCE_CAP_EXCEEDED}; else null. The caller's own, so shown as recorded
 * @param limitValue the refusing Limit's value when it was declined, for a Limit decline; else null
 * @param createdAt when the top-up was opened; Activity lists it at this instant
 * @param settledAt when it left Pending; null while Pending
 */
public record FundingResponse(
        UUID id,
        MoneyResponse amount,
        String status,
        @Nullable String declineReason,
        @Nullable MoneyResponse limitValue,
        Instant createdAt,
        @Nullable Instant settledAt) {

    public static FundingResponse of(Funding funding) {
        FundingDeclineReason reason = funding.declineReason();
        Money limitValue = funding.limitValue();
        return new FundingResponse(
                funding.id(),
                MoneyResponse.of(funding.amount()),
                status(funding.status()),
                reason == null ? null : reason.code(),
                limitValue == null ? null : MoneyResponse.of(limitValue),
                funding.createdAt(),
                funding.settledAt());
    }

    /** Spelled out, so renaming a Java constant never changes the API. */
    private static String status(FundingStatus status) {
        return switch (status) {
            case PENDING -> "PENDING";
            case COMPLETED -> "COMPLETED";
            case DECLINED -> "DECLINED";
            case CANCELLED -> "CANCELLED";
        };
    }
}
