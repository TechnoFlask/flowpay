package io.github.technoflask.flowpay.platform.constraints;

/** What a database constraint violation means (ADR-0007), and so how it is answered and logged. */
public enum ConstraintCategory {
    /**
     * The constraint is the concurrency mechanism. The call site turns the violation into a domain
     * outcome; one that reaches the exception handler is a bug, answered as a 500.
     */
    EXPECTED,
    /**
     * Client input that Java validation should have rejected: 422, and an ERROR naming the rule.
     */
    VALIDATION_GAP,
    /** A money or data invariant that Java failed to protect: 500, ERROR and alert. */
    INVARIANT_BREACH
}
