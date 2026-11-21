package io.github.technoflask.flowpay.platform.authz;

import java.util.Objects;
import java.util.UUID;

/**
 * A Top-up, as its policies see it. The {@code ops} actions on it are role gates, so only its id is
 * needed; owner attributes join when a Customer action needs them.
 */
public record TopUpResource(UUID topUpId) implements Resource {

    public TopUpResource {
        Objects.requireNonNull(topUpId, "topUpId");
    }
}
