package io.github.technoflask.flowpay.platform.authz;

/** Who may read the admin summary (ADR-0010). */
final class SummaryPolicies {

    private SummaryPolicies() {}

    /** Only {@code admin} may read it; {@code ops} sits beside it, not above it. */
    static Decision view(AuthzContext context) {
        return StaffRole.ADMIN.only(context, Admin.REPORTING_DENIED);
    }
}
