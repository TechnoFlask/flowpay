package io.github.technoflask.flowpay.platform.authz;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * The staff realm roles (ADR-0010): each owns the endpoints under its own path prefix, and neither
 * inherits from the other. Staff exist only through the Keycloak realm config.
 *
 * <p>Each role's endpoints are guarded twice. The filter chain refuses any caller without the role
 * on {@link #pathPrefix()}{@code /**}, in every service, before a controller runs; the use case's
 * policy then checks the same role with {@link #only}, so an endpoint mounted outside the prefix is
 * still guarded. Both answer 403 with the service's code ({@link StaffGate}): a role gate reveals
 * nothing, so it is never a 404.
 *
 * <p>The names and prefixes live in {@link Ops} and {@link Admin} as constants, so controllers can
 * use them in mapping annotations; this enum is the list the filter chain and the audit walk.
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum StaffRole {
    /**
     * Money operations: manual settlements, refund retries, dispute money steps, cancelling stale
     * Fundings.
     */
    OPS(Ops.ROLE, Ops.PATH_PREFIX),

    /** Reads the reporting dashboards; moves no money. */
    ADMIN(Admin.ROLE, Admin.PATH_PREFIX);

    /** The Keycloak realm role, without Spring's {@code ROLE_} prefix. */
    private final String role;

    /** Every endpoint of the role starts with this, so the edge gates them all with one rule. */
    private final String pathPrefix;

    /** The audited action name for the filter chain's gate, which runs before any use case. */
    public String pathAction() {
        return name() + "_PATH";
    }

    /** The policy for an action only this role may take. */
    Decision only(AuthzContext context, String deniedCode) {
        return context.subject().hasRole(role) ? Decision.allow() : Decision.forbid(deniedCode);
    }
}
