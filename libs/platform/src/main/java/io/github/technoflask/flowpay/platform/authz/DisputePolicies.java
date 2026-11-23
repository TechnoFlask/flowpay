package io.github.technoflask.flowpay.platform.authz;

/** Who may do what with a dispute (ADR-0010). */
final class DisputePolicies {

    private DisputePolicies() {}

    /**
     * Only {@code ops} may decide a money step its workflow holds: retry it, or record that it was
     * settled by hand. A role gate, so anyone else is forbidden (403), not concealed.
     */
    static Decision decideMoneyStep(AuthzContext context) {
        return context.subject().hasRole(TopUpPolicies.OPS)
                ? Decision.allow()
                : Decision.forbid("PAYMENT_OPS_ONLY");
    }
}
