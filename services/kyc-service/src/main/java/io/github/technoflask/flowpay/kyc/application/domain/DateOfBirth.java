package io.github.technoflask.flowpay.kyc.application.domain;

import java.time.LocalDate;
import java.time.Period;

/**
 * The Customer's date of birth. A Customer must be an adult: a minor's wallet needs a guardian
 * flow, which FlowPay does not have.
 *
 * <p>The age rules apply at submission only ({@link #of}). Evidence decrypted years later is still
 * a valid date of birth, so the constructor checks presence alone.
 */
public record DateOfBirth(LocalDate value) {

    private static final String FIELD = "dateOfBirth";
    private static final int MIN_AGE = 18;
    private static final int MAX_AGE = 120;

    public DateOfBirth {
        if (value == null) {
            throw new InvalidIdentityDetailException(FIELD, "is required");
        }
    }

    /**
     * @param today the date in India, where the Customer's age is counted
     */
    public static DateOfBirth of(LocalDate value, LocalDate today) {
        DateOfBirth dateOfBirth = new DateOfBirth(value);
        if (value.isAfter(today)) {
            throw new InvalidIdentityDetailException(FIELD, "must not be in the future");
        }
        int age = Period.between(value, today).getYears();
        if (age < MIN_AGE) {
            throw new InvalidIdentityDetailException(
                    FIELD, "must be at least " + MIN_AGE + " years ago");
        }
        if (age > MAX_AGE) {
            throw new InvalidIdentityDetailException(
                    FIELD, "must be at most " + MAX_AGE + " years ago");
        }
        return dateOfBirth;
    }

    @Override
    public String toString() {
        return "DateOfBirth[****-**-**]";
    }
}
