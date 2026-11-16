package io.github.technoflask.flowpay.platform.authz;

import java.util.Objects;
import java.util.UUID;

/**
 * What the Transfer policies read: the two parties, and whether the Transfer was Completed, which
 * gates whether its recipient may see it at all. Never its amount or reason.
 */
public record TransferResource(UUID senderCustomerId, UUID recipientCustomerId, boolean completed)
        implements Resource {

    public TransferResource {
        Objects.requireNonNull(senderCustomerId, "senderCustomerId");
        Objects.requireNonNull(recipientCustomerId, "recipientCustomerId");
    }
}
