package io.github.technoflask.flowpay.platform.authz;

/** Who may do what with a Top-up (ADR-0010). */
final class TopUpPolicies {

    private TopUpPolicies() {}

    /** Only {@code ops} may record that a failed refund was paid back outside Stripe (S-21.9). */
    static Decision settleManually(AuthzContext context) {
        return StaffRole.OPS.only(context, Ops.PAYMENT_DENIED);
    }

    /** Only {@code ops} may retry a refund held for an operator (S-21.14). */
    static Decision retryRefund(AuthzContext context) {
        return StaffRole.OPS.only(context, Ops.PAYMENT_DENIED);
    }
}
