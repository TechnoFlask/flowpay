package io.github.technoflask.flowpay.wallet.transfer.domain;

import io.github.technoflask.flowpay.wallet.shared.text.OneLine;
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

    public static final int MAX_CHARACTERS = 100;

    public TransferNote {
        Objects.requireNonNull(value, "value");
        String problem = OneLine.problem(value, MAX_CHARACTERS);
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

    @Override
    public String toString() {
        return value;
    }
}
