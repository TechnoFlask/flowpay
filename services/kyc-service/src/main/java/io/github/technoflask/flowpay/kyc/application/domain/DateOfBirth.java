package io.github.technoflask.flowpay.kyc.application.domain;

import java.time.LocalDate;
import java.time.Period;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/**
 * The Customer's date of birth. A Customer must be an adult: a minor's wallet needs a guardian
 * flow, which FlowPay does not have.
 *
 * <p>The age rules apply at submission only ({@link #parse}, {@link #of}). Evidence decrypted years
 * later is still a valid date of birth, so the constructor checks presence alone.
 */
public record DateOfBirth(LocalDate value) {

    private static final String FIELD = "dateOfBirth";
    private static final int MIN_AGE = 18;
    private static final int MAX_AGE = 120;

    public DateOfBirth {
        Objects.requireNonNull(value, "value");
    }

    /**
     * A submitted date of birth, with the age rules.
     *
     * @param raw as the Customer typed it, {@code yyyy-MM-dd}
     * @param today the date in India, where the Customer's age is counted
     */
    public static DateOfBirth parse(String raw, LocalDate today) {
        LocalDate value;
        try {
            value = LocalDate.parse(raw);
        } catch (DateTimeParseException _) {
            // Not chained: the parser's message quotes the input, which is PII.
            throw new InvalidIdentityDetailException(FIELD, "must be a real date as yyyy-MM-dd");
        }
        return of(value, today);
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
