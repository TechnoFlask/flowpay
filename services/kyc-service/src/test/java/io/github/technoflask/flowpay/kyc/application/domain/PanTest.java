package io.github.technoflask.flowpay.kyc.application.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class PanTest {

    @Test
    void trimsAndUppercases() {
        assertThat(Pan.parse("  abcpe1234f ").value()).isEqualTo("ABCPE1234F");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   "})
    void isRequired(String raw) {
        assertThatThrownBy(() -> Pan.parse(raw))
                .isInstanceOfSatisfying(
                        InvalidIdentityDetailException.class,
                        e -> assertThat(e.field()).isEqualTo("pan"))
                .hasMessage("pan is required");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ABCPE1234", // too short
                "ABCPE1234FG", // too long
                "ABCPE12345", // digit at the end
                "ABCP11234F", // digit in the name letters
                "AB1PE1234F",
                "ABCPEX234F", // letter in the digits
                "ABCPE 1234F",
                "ABCCE1234F", // a company's PAN
                "ABCTE1234F", // a trust's PAN
                "ÄBCPE1234F",
            })
    void rejectsAnythingButAnIndividualsPan(String raw) {
        assertThatThrownBy(() -> Pan.parse(raw))
                .isInstanceOf(InvalidIdentityDetailException.class)
                .hasMessage("pan must be an individual's PAN, like ABCPE1234F");
    }

    @Test
    void errorsNeverEchoTheValue() {
        assertThatThrownBy(() -> Pan.parse("ABCCE9876F")).message().doesNotContain("9876");
    }

    @Test
    void masksAllButTheDigitsAndTheCheckLetter() {
        assertThat(Pan.parse("ABCPE1234F")).hasToString("Pan[XXXXX1234F]");
    }

    @Test
    void theConstructorOnlyAcceptsNormalisedValues() {
        assertThatThrownBy(() -> new Pan("abcpe1234f"))
                .isInstanceOf(InvalidIdentityDetailException.class);
    }

    @Test
    void isAValue() {
        assertThat(Pan.parse("abcpe1234f")).isEqualTo(Pan.parse("ABCPE1234F"));
    }
}
