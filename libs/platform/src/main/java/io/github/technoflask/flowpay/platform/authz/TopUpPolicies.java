package io.github.technoflask.flowpay.platform.authz;

/** Who may do what with a Top-up (ADR-0010). */
final class TopUpPolicies {

    static final String OPS = "ops";

    private TopUpPolicies() {}

    /**
     * Only {@code ops} may record that a failed refund was paid back outside Stripe (S-21.9). A
     * role gate reveals nothing about the Top-up, so anyone else is forbidden (403), not concealed.
     */
    static Decision settleManually(AuthzContext context) {
        return context.subject().hasRole(OPS)
                ? Decision.allow()
                : Decision.forbid("PAYMENT_OPS_ONLY");
    }
}
