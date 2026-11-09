package io.github.technoflask.flowpay.kyc.application.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class LegalNameTest {

    @Test
    void trimsAndCollapsesWhitespace() {
        assertThat(LegalName.parse("  Asha   Rani  Verma ").value()).isEqualTo("Asha Rani Verma");
    }

    @Test
    void treatsUnicodeSpacesAsSpaces() {
        assertThat(LegalName.parse("Asha  Verma").value()).isEqualTo("Asha Verma");
    }

    /** "é" typed as e + combining acute becomes the single precomposed character. */
    @Test
    void normalisesToNfc() {
        assertThat(LegalName.parse("René").value()).isEqualTo("René");
    }

    @Test
    void acceptsAnyScript() {
        assertThat(LegalName.parse("आशा वर्मा").value()).isEqualTo("आशा वर्मा");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", " "})
    void isRequired(String raw) {
        assertThatThrownBy(() -> LegalName.parse(raw))
                .isInstanceOfSatisfying(
                        InvalidIdentityDetailException.class,
                        e -> assertThat(e.field()).isEqualTo("legalName"))
                .hasMessage("legalName is required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"Asha\tVerma", "Asha\nVerma", "Asha\u0000Verma", "Asha\u007FVerma"})
    void rejectsControlCharacters(String raw) {
        assertThatThrownBy(() -> LegalName.parse(raw))
                .isInstanceOf(InvalidIdentityDetailException.class)
                .hasMessage("legalName must not contain control characters");
    }

    @Test
    void allowsAHundredCharacters() {
        assertThat(LegalName.parse("a".repeat(100)).value()).hasSize(100);
    }

    @Test
    void rejectsMoreThanAHundredCharacters() {
        assertThatThrownBy(() -> LegalName.parse("a".repeat(101)))
                .isInstanceOf(InvalidIdentityDetailException.class)
                .hasMessage("legalName must be at most 100 characters");
    }

    /** Counted after normalising, and in characters, not UTF-16 units. */
    @Test
    void countsCharactersNotCodeUnits() {
        assertThat(LegalName.parse("𝐀".repeat(100)).value()).isNotEmpty();
    }

    @Test
    void masksToInitials() {
        assertThat(LegalName.parse("Asha Rani Verma")).hasToString("LegalName[A. R. V.]");
    }

    @Test
    void theConstructorOnlyAcceptsNormalisedValues() {
        assertThatThrownBy(() -> new LegalName(" Asha  Verma"))
                .isInstanceOf(InvalidIdentityDetailException.class);
    }
}
