package io.github.technoflask.flowpay.platform.authz;

/**
 * A pure authorization rule: no Spring, I/O or clock, only what the context carries (ADR-0010).
 * Tested as a decision table.
 */
@FunctionalInterface
public interface Policy {

    Decision evaluate(AuthzContext context);
}
