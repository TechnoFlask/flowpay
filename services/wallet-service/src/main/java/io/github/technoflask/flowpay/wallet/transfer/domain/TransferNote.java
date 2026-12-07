package io.github.technoflask.flowpay.wallet.transfer.domain;

import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The sender's note to the recipient: at most {@value #MAX_CHARACTERS} characters, trimmed, with no
 * control characters, line breaks or text-direction overrides. Characters are Unicode code points,
 * so an emoji counts as one (Java's {@code String.length()} would count two), the same count as
 * {@code ck_transfer_note}'s {@code char_length}.
 */
public record TransferNote(String value) {

    private static final int MAX_CHARACTERS = 100;

    public TransferNote {
        Objects.requireNonNull(value, "value");
        String problem = problem(value);
        if (problem != null) {
            throw new IllegalArgumentException("Not a note: " + problem);
        }
    }

    /**
     * The note a sender typed, trimmed; empty for none or a blank one.
     *
     * @throws IllegalArgumentException if it is too long or has a control character or line break
     */
    public static Optional<TransferNote> fromInput(@Nullable String input) {
        if (input == null || input.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new TransferNote(input.strip()));
    }

    /**
     * What is wrong with a sender's input once trimmed, or null if it makes a note (or none). For
     * the API's validation, which answers before anything is written.
     */
    public static @Nullable String problemWithInput(@Nullable String input) {
        return input == null || input.isBlank() ? null : problem(input.strip());
    }

    private static @Nullable String problem(String value) {
        if (value.isEmpty() || !value.strip().equals(value)) {
            return "be trimmed and not blank";
        }
        if (value.codePointCount(0, value.length()) > MAX_CHARACTERS) {
            return "be at most " + MAX_CHARACTERS + " characters";
        }
        if (value.codePoints().anyMatch(TransferNote::isRefused)) {
            return "have no line breaks, control characters or text-direction overrides";
        }
        return null;
    }

    private static boolean isRefused(int codePoint) {
        // Direction overrides and isolates (U+202A–U+202E, U+2066–U+2069) can make a note read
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

    @Override
    public String toString() {
        return value;
    }
}
