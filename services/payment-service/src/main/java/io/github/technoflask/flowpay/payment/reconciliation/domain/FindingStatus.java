package io.github.technoflask.flowpay.payment.reconciliation.domain;

/**
 * Where a stored finding stands (S-24.6). Same values as {@code ck_reconciliation_finding_status}.
 */
public enum FindingStatus {
    /** The last complete run of its day still found it. */
    OPEN,
    /**
     * A later complete run of its day no longer found it: we and Stripe agree now. The job's word.
     */
    CLEARED,
    /** A human looked into it and wrote what happened. Never written by the job. */
    RESOLVED
}
