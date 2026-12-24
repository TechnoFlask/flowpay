package io.github.technoflask.flowpay.platform.authz;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** Who may do what with a dispute (ADR-0010). */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class DisputePolicies {

    /**
     * Only {@code ops} may decide a money step its workflow holds: retry it, or record that it was
     * settled by hand.
     */
    static Decision decideMoneyStep(AuthzContext context) {
        return StaffRole.OPS.only(context, Ops.PAYMENT_DENIED);
    }
}
