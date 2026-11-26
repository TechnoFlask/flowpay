package io.github.technoflask.flowpay.platform.authz;

/**
 * The {@code admin} role's constants (ADR-0010): its realm role name, the path prefix every admin
 * endpoint lives under, and each context's code for refusing a non-admin caller. How the role is
 * guarded is {@link StaffRole#ADMIN}'s. An admin only reads dashboards; it is not above {@code ops}
 * and takes none of its actions.
 */
public final class Admin {

    /** The Keycloak realm role, without Spring's {@code ROLE_} prefix. */
    public static final String ROLE = "admin";

    /** Every admin endpoint's path starts with this. */
    public static final String PATH_PREFIX = "/v1/admin";

    /** reporting's code for a non-admin caller, prefixed by its context like every service code. */
    public static final String REPORTING_DENIED = "REPORTING_ADMIN_ONLY";

    private Admin() {}
}
