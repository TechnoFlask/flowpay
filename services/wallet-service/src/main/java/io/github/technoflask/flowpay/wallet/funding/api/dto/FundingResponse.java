package io.github.technoflask.flowpay.wallet.funding.api.dto;

import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.wallet.api.dto.MoneyResponse;
import java.time.Instant;
import java.util.UUID;

/** A Completed Funding. {@code status} is always {@code COMPLETED}: a Declined one is a problem. */
public record FundingResponse(UUID id, String status, MoneyResponse amount, Instant createdAt) {

    public static FundingResponse of(Funding funding) {
        return new FundingResponse(
                funding.id(),
                funding.status().name(),
                MoneyResponse.of(funding.amount()),
                funding.createdAt());
    }
}
