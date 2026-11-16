package io.github.technoflask.flowpay.wallet.funding.api;

import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.wallet.api.MoneyResponse;
import java.time.Instant;
import java.util.UUID;

/** A Completed Funding. {@code status} is always {@code COMPLETED}: a Declined one is a problem. */
record FundingResponse(UUID id, String status, MoneyResponse amount, Instant createdAt) {

    static FundingResponse of(Funding funding) {
        return new FundingResponse(
                funding.id(),
                funding.status().name(),
                MoneyResponse.of(funding.amount()),
                funding.createdAt());
    }
}
