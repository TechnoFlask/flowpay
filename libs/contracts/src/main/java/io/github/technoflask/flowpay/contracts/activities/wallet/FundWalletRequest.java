package io.github.technoflask.flowpay.contracts.activities.wallet;

import java.util.Objects;
import java.util.UUID;

/**
 * Input of {@code FundWallet} v1. It carries no amount: the amount was fixed when the Funding was
 * opened, so a caller can't complete a Funding for more than it opened.
 *
 * @param topUpId the top-up whose PENDING Funding is completed
 */
public record FundWalletRequest(UUID topUpId) {
    public FundWalletRequest {
        Objects.requireNonNull(topUpId, "topUpId");
    }
}
