package io.github.technoflask.flowpay.contracts.activities.wallet;

import java.util.Objects;
import java.util.UUID;

/**
 * Input of {@code CancelFunding} v1.
 *
 * @param topUpId the top-up whose PENDING Funding is cancelled
 */
public record CancelFundingRequest(UUID topUpId) {
    public CancelFundingRequest {
        Objects.requireNonNull(topUpId, "topUpId");
    }
}
