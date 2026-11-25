package io.github.technoflask.flowpay.payment.reconciliation.domain;

import java.util.Objects;

/**
 * One disagreement a check found. With its day, {@code reference} and {@code kind} are its natural
 * key (S-24.6): the same disagreement found again, from either direction, is the same row.
 *
 * @param reference the id it is about: Stripe's {@code pi_}, {@code re_}, {@code ch_} or dispute id
 * @param inFlight caused by a record still moving, on the day's first look (S-24.4)
 * @param detail what each side says, for the human
 */
public record Finding(String reference, FindingKind kind, boolean inFlight, String detail) {

    public Finding {
        Objects.requireNonNull(reference, "reference");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(detail, "detail");
    }

    static Finding mismatch(String reference, FindingKind kind, String detail) {
        return new Finding(reference, kind, false, detail);
    }

    /** In flight if the record is moving and the look forgives that; else a mismatch. */
    static Finding moving(String reference, FindingKind kind, Look look, String detail) {
        return new Finding(reference, kind, look.forgivesMoving(), detail);
    }
}
