package io.github.technoflask.flowpay.platform.authz;

import io.github.technoflask.flowpay.platform.authz.Decision.Deny;
import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * Thrown by the enforcement point for a Deny. It rolls back the use case's transaction and is
 * answered 404 or 403 by the Deny's exposure.
 */
@Getter
@Accessors(fluent = true)
public final class PolicyDeniedException extends RuntimeException {

    private final Deny deny;

    public PolicyDeniedException(Deny deny) {
        super("Denied: " + deny.reason());
        this.deny = deny;
    }
}
