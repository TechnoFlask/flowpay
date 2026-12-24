package io.github.technoflask.flowpay.platform.authz;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Who may do what with a Funding (ADR-0010). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class FundingPolicies {

    /** Only {@code ops} may cancel a stale Pending Funding, after checking Stripe. */
    static Decision cancelStale(AuthzContext context) {
        return StaffRole.OPS.only(context, Ops.WALLET_DENIED);
    }
}
