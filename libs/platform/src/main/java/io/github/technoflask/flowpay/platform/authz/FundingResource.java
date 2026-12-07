package io.github.technoflask.flowpay.platform.authz;

import java.util.Objects;
import java.util.UUID;

/**
 * A Funding, as its policies see it. The {@code ops} action on it is a role gate, so only its id is
 * needed; owner attributes join when a Customer action needs them.
 */
public record FundingResource(UUID fundingId) implements Resource {

    public FundingResource {
        Objects.requireNonNull(fundingId, "fundingId");
    }
}
