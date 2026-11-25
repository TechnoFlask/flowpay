package io.github.technoflask.flowpay.contracts.activities.wallet;

import java.util.UUID;

/**
 * Input of {@code CancelFunding} v1.
 *
 * @param topUpId the top-up whose PENDING Funding is cancelled
 */
public record CancelFundingRequest(UUID topUpId) {}
