package io.github.technoflask.flowpay.platform.authz;

import java.util.Objects;

/**
 * A service with a staff role's endpoints declares one bean of this per role, naming the code its
 * edge gate answers a caller without the role with: the same code its policies for that role use,
 * such as {@link Ops#PAYMENT_DENIED}. A role a service declares no gate for is still guarded on its
 * prefix, answered with the platform's generic {@code ACCESS_DENIED}.
 *
 * @param role the staff role whose path prefix this gate answers for
 * @param deniedCode UPPER_SNAKE_CASE, prefixed by the service's context (ADR-0012)
 */
public record StaffGate(StaffRole role, String deniedCode) {

    public StaffGate {
        Objects.requireNonNull(role, "role");
        // Validates the code's format now, at startup, rather than on the first refusal.
        Decision.forbid(deniedCode);
    }
}
