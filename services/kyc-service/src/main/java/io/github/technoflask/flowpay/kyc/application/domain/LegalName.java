package io.github.technoflask.flowpay.kyc.application.domain;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The Customer's legal name, in any script. Only the shape is checked: names vary too much for
 * anything stricter, and the Identity Registry confirms the name itself.
 *
 * @param value normalised: NFC, single spaces, no surrounding whitespace, 1 to 100 characters
 */
public record LegalName(String value) {

    private static final String FIELD = "legalName";
    private static final int MAX_LENGTH = 100;
    private static final Pattern SPACES = Pattern.compile("\\p{Z}+");

    public LegalName {
        if (value == null) {
            throw new InvalidIdentityDetailException(FIELD, "is required");
        }
        if (value.codePoints().anyMatch(c -> Character.getType(c) == Character.CONTROL)) {
            throw new InvalidIdentityDetailException(FIELD, "must not contain control characters");
        }
        String normalised = normalise(value);
        if (normalised.isEmpty()) {
            throw new InvalidIdentityDetailException(FIELD, "is required");
        }
        if (!normalised.equals(value)) {
            throw new InvalidIdentityDetailException(FIELD, "must be normalised");
        }
        if (value.codePointCount(0, value.length()) > MAX_LENGTH) {
            throw new InvalidIdentityDetailException(
                    FIELD, "must be at most " + MAX_LENGTH + " characters");
        }
    }

    /** Tabs and line breaks are control characters, so they are rejected, not collapsed. */
    public static LegalName parse(String raw) {
        if (raw == null
                || raw.codePoints().anyMatch(c -> Character.getType(c) == Character.CONTROL)) {
            return new LegalName(raw);
        }
        return new LegalName(normalise(raw));
    }

    private static String normalise(String raw) {
        String composed = Normalizer.normalize(raw, Normalizer.Form.NFC);
        return SPACES.matcher(composed).replaceAll(" ").strip();
    }

    /** Initials only, such as {@code A. V.}. */
    @Override
    public String toString() {
        return Arrays.stream(value.split(" "))
                .map(word -> Character.toString(word.codePointAt(0)) + ".")
                .collect(Collectors.joining(" ", "LegalName[", "]"));
    }
}
