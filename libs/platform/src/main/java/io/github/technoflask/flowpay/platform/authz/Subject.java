package io.github.technoflask.flowpay.platform.authz;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Who is asking: the token's {@code sub} and Keycloak realm roles (ADR-0009). Attributes loaded
 * from a service's tables are added here as features need them.
 *
 * @param roles realm role names without Spring's {@code ROLE_} prefix, e.g. {@code ops}
 */
public record Subject(UUID customerId, Set<String> roles) {

    public Subject {
        Objects.requireNonNull(customerId, "customerId");
        roles = Set.copyOf(roles);
    }

    public boolean hasRole(String role) {
        return roles.contains(role);
    }
}
