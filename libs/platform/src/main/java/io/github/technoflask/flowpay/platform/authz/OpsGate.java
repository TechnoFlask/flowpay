package io.github.technoflask.flowpay.platform.authz;

/**
 * A service with ops endpoints declares one bean of this, naming the code its edge gate answers a
 * non-ops caller with: the same code its ops policies use, such as {@link Ops#PAYMENT_DENIED}. A
 * service without one answers the platform's generic {@code ACCESS_DENIED}.
 *
 * @param deniedCode UPPER_SNAKE_CASE, prefixed by the service's context (ADR-0012)
 */
public record OpsGate(String deniedCode) {

    public OpsGate {
        // Validates the code's format now, at startup, rather than on the first refusal.
        Decision.forbid(deniedCode);
    }
}
