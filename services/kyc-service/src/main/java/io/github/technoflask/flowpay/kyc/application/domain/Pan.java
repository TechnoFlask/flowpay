package io.github.technoflask.flowpay.kyc.application.domain;

import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * An individual's Permanent Account Number: five letters, four digits, a check letter. The fourth
 * letter is the holder type, and only {@code P} (a person) can open a personal wallet.
 *
 * @param value normalised: no surrounding whitespace, upper case
 */
public record Pan(String value) {

    private static final String FIELD = "pan";
    private static final Pattern INDIVIDUAL = Pattern.compile("[A-Z]{3}P[A-Z][0-9]{4}[A-Z]");

    public Pan {
        Objects.requireNonNull(value, "value");
        if (value.isEmpty()) {
            throw new InvalidIdentityDetailException(FIELD, "is required");
        }
        if (!INDIVIDUAL.matcher(value).matches()) {
            throw new InvalidIdentityDetailException(
                    FIELD, "must be an individual's PAN, like ABCPE1234F");
        }
    }

    /**
     * @param raw as the Customer typed it
     */
    public static Pan parse(String raw) {
        return new Pan(raw.strip().toUpperCase(Locale.ROOT));
    }

    /**
     * Nothing of the value: most of a PAN is predictable, so even a partial one identifies a
     * person.
     */
    @Override
    public String toString() {
        return "Pan[***]";
    }
}
