package io.github.technoflask.flowpay.platform.authz;

import java.util.Objects;

/**
 * A dispute, as its policies see it. Its only actions are {@code ops} role gates, so only its id is
 * needed.
 *
 * @param disputeId the provider's dispute id, opaque
 */
public record DisputeResource(String disputeId) implements Resource {

    public DisputeResource {
        Objects.requireNonNull(disputeId, "disputeId");
    }
}
