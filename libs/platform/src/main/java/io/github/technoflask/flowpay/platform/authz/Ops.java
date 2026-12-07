package io.github.technoflask.flowpay.platform.authz;

/**
 * The {@code ops} role's constants (ADR-0010): its realm role name, the path prefix every ops
 * endpoint lives under, and each context's code for refusing a non-ops caller. How the role is
 * guarded is {@link StaffRole#OPS}'s.
 */
public final class Ops {

    /** The Keycloak realm role, without Spring's {@code ROLE_} prefix. */
    public static final String ROLE = "ops";

    /** Every ops endpoint's path starts with this. */
    public static final String PATH_PREFIX = "/v1/ops";

    /** payment's code for a non-ops caller, prefixed by its context like every service code. */
    public static final String PAYMENT_DENIED = "PAYMENT_OPS_ONLY";

    /** wallet's code for a non-ops caller. */
    public static final String WALLET_DENIED = "WALLET_OPS_ONLY";

    private Ops() {}
}
