package io.github.technoflask.flowpay.platform.authz;

/** Who may do what with a dispute (ADR-0010). */
final class DisputePolicies {

    private DisputePolicies() {}

    /**
     * Only {@code ops} may decide a money step its workflow holds: retry it, or record that it was
     * settled by hand.
     */
    static Decision decideMoneyStep(AuthzContext context) {
        return StaffRole.OPS.only(context, Ops.PAYMENT_DENIED);
    }
}
