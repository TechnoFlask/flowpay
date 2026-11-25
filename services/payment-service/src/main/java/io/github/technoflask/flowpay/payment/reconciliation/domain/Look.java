package io.github.technoflask.flowpay.payment.reconciliation.domain;

/**
 * Which time a day is being checked (S-24.4). Each night checks yesterday for the first time and
 * the day before for the second, so a record still moving on the first look gets another chance to
 * settle before it is called a mismatch.
 */
public enum Look {
    /** A record still in a moving state is reported in flight. */
    FIRST,
    /** Still moving a day later: a mismatch. */
    SECOND;

    /** Whether a disagreement caused by a record still moving is only in flight on this look. */
    public boolean forgivesMoving() {
        return this == FIRST;
    }
}
