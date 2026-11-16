package io.github.technoflask.flowpay.wallet.transfer.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class TransferNoteTest {

    @Test
    void isTrimmed() {
        assertThat(TransferNote.fromInput("  dinner  ")).contains(new TransferNote("dinner"));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "　"})
    void blankIsNoNote(String input) {
        assertThat(TransferNote.fromInput(input)).isEmpty();
        assertThat(TransferNote.problemWithInput(input)).isNull();
    }

    /** Characters are code points: 100 emoji are 200 UTF-16 units, and still fit. */
    @Test
    void countsCharactersNotUtf16Units() {
        String hundredPizzas = "🍕".repeat(100);
        assertThat(hundredPizzas.length()).isEqualTo(200);

        assertThat(TransferNote.fromInput(hundredPizzas)).isPresent();
        assertThat(TransferNote.problemWithInput(hundredPizzas + "🍕")).contains("100");
    }

    @Test
    void allowsExactlyAHundredCharacters() {
        assertThat(TransferNote.fromInput("a".repeat(100))).isPresent();
        assertThatIllegalArgumentException()
                .isThrownBy(() -> TransferNote.fromInput("a".repeat(101)));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "two\nlines",
                "tab\there",
                "nul\u0000",
                "line\u2028sep",
                "bell\u0007",
                "c1\u0085control",
                "lone\uD800surrogate",
                "flip\u202Eed",
                "isolate\u2067d"
            })
    void refusesLineBreaksAndControlCharacters(String input) {
        assertThat(TransferNote.problemWithInput(input)).isNotNull();
        assertThatIllegalArgumentException().isThrownBy(() -> TransferNote.fromInput(input));
    }

    /** The zero-width joiner is a format character, but emoji sequences need it. */
    @Test
    void allowsEmojiJoinedByZeroWidthJoiners() {
        assertThat(TransferNote.fromInput("family 👨\u200D👩\u200D👧")).isPresent();
    }

    @Test
    void cannotBeBuiltUntrimmedOrBlank() {
        assertThatIllegalArgumentException().isThrownBy(() -> new TransferNote(" x"));
        assertThatIllegalArgumentException().isThrownBy(() -> new TransferNote(""));
    }
}
