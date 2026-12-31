package io.github.technoflask.flowpay.e2e;

/**
 * FlowPay's staff, as infra/keycloak's realm file creates them: one user per realm role, with the
 * local stack's well-known passwords (infra/README.md, "Keycloak").
 */
final class Staff {

    private Staff() {}

    /** The {@code admin} role's user: reads the reporting dashboards. */
    static String admin() {
        return Keycloak.token("admin@flowpay.local", "flowpay-admin");
    }

    /** The {@code ops} role's user: beside admin, not above or below it. */
    static String ops() {
        return Keycloak.token("ops@flowpay.local", "flowpay-ops");
    }
}
