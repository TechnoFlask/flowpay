package io.github.technoflask.flowpay.platform.authz;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Who may read the admin summary (ADR-0010). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class SummaryPolicies {

    /** Only {@code admin} may read it; {@code ops} sits beside it, not above it. */
    static Decision view(AuthzContext context) {
        return StaffRole.ADMIN.only(context, Admin.REPORTING_DENIED);
    }
}
