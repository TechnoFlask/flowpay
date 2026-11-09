package io.github.technoflask.flowpay.kyc.application.domain;

/**
 * An identity detail broke a rule. The message names the field and the rule, never the value: the
 * value is PII and messages reach logs.
 */
public final class InvalidIdentityDetailException extends IllegalArgumentException {

    private final String field;

    InvalidIdentityDetailException(String field, String rule) {
        super(field + " " + rule);
        this.field = field;
    }

    /** The request's JSON property: {@code legalName}, {@code dateOfBirth} or {@code pan}. */
    public String field() {
        return field;
    }
}
