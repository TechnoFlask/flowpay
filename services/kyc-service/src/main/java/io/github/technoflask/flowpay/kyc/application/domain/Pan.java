package io.github.technoflask.flowpay.kyc.application.domain;

import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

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
        if (value == null || value.isEmpty()) {
            throw new InvalidIdentityDetailException(FIELD, "is required");
        }
        if (!INDIVIDUAL.matcher(value).matches()) {
            throw new InvalidIdentityDetailException(
                    FIELD, "must be an individual's PAN, like ABCPE1234F");
        }
    }

    /**
     * @param raw as the Customer typed it; null when the request left it out
     */
    public static Pan parse(@Nullable String raw) {
        if (raw == null) {
            throw new InvalidIdentityDetailException(FIELD, "is required");
        }
        return new Pan(raw.strip().toUpperCase(Locale.ROOT));
    }

    /** Only the digits and the check letter, as on a masked card. */
    @Override
    public String toString() {
        return "Pan[XXXXX" + value.substring(5) + "]";
    }
}
