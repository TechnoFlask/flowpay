package io.github.technoflask.flowpay.platform.authz;

/**
 * The {@code ops} role in one place (ADR-0010): its realm role name, the path prefix every ops
 * endpoint lives under, and each context's code for refusing a non-ops caller.
 *
 * <p>Ops endpoints are guarded twice. The filter chain refuses any caller without the role on
 * {@value #PATH_PREFIX}{@code /**} before a controller runs; the use case's policy then checks the
 * same role, so an endpoint mounted outside the prefix is still guarded. Both answer 403 with the
 * service's code ({@link OpsGate}). One role serves every service; only the code is per context
 * (ADR-0012). When finer roles arrive, policies switch from this role to permissions; only this
 * package changes.
 */
public final class Ops {

    /** The Keycloak realm role, without Spring's {@code ROLE_} prefix. */
    public static final String ROLE = "ops";

    /** Every ops endpoint's path starts with this, so the edge can gate them all with one rule. */
    public static final String PATH_PREFIX = "/v1/ops";

    /** payment's code for a non-ops caller, prefixed by its context like every service code. */
    public static final String PAYMENT_DENIED = "PAYMENT_OPS_ONLY";

    private Ops() {}

    /** The policy for an ops-only action: a role gate reveals nothing, so it is 403, not 404. */
    static Decision only(AuthzContext context, String deniedCode) {
        return context.subject().hasRole(ROLE) ? Decision.allow() : Decision.forbid(deniedCode);
    }
}
