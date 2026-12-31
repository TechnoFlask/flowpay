package io.github.technoflask.flowpay.wallet.shared.text;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** The rule for a short line a Customer typed that others, or they themselves, will read. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class OneLine {

    /**
     * What is wrong with the text, worded to follow "must", or null if nothing is. Characters are
     * code points, which {@code @Size} would miscount.
     */
    public static @Nullable String problem(String value, int maxCharacters) {
        if (value.isEmpty() || !value.strip().equals(value)) {
            return "be trimmed and not blank";
        }
        if (value.codePointCount(0, value.length()) > maxCharacters) {
            return "be at most " + maxCharacters + " characters";
        }
        if (value.codePoints().anyMatch(OneLine::isRefused)) {
            return "have no line breaks, control characters or text-direction overrides";
        }
        return null;
    }

    private static boolean isRefused(int codePoint) {
        // Direction overrides and isolates (U+202A–U+202E, U+2066–U+2069) can make a line read
        // differently from what was sent once a notification wraps it. Other format characters,
        // such as the zero-width joiner in family and skin-tone emoji, stay allowed.
        if ((codePoint >= 0x202A && codePoint <= 0x202E)
                || (codePoint >= 0x2066 && codePoint <= 0x2069)) {
            return true;
        }
        int type = Character.getType(codePoint);
        // A lone surrogate (a paired one is already one code point here) is not text: stored, it
        // would be mangled or refused by the database.
        return type == Character.CONTROL
                || type == Character.LINE_SEPARATOR
                || type == Character.PARAGRAPH_SEPARATOR
                || type == Character.SURROGATE;
    }
}
