package io.github.technoflask.flowpay.platform.authz;

import java.util.Objects;

/** Everything a policy decides on (ADR-0010). */
public record AuthzContext(
        Subject subject, Action action, Resource resource, Environment environment) {

    public AuthzContext {
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(environment, "environment");
        // A mismatch is a bug in the calling use case, not a Deny.
        if (!action.resourceType().isInstance(resource)) {
            throw new IllegalArgumentException(
                    "%s acts on %s, not %s"
                            .formatted(
                                    action.name(),
                                    action.resourceType().getSimpleName(),
                                    resource.getClass().getSimpleName()));
        }
    }
}
