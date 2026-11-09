package io.github.technoflask.flowpay.wallet.wallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class HandleTest {

    @Test
    void isAdjectiveNounAndFiveZeroPaddedDigits() {
        assertThat(Handle.of("lucky", "comet", 4217).value())
                .isEqualTo("lucky.comet.04217@flowpay");
        assertThat(Handle.of("a", "b", 0).value()).isEqualTo("a.b.00000@flowpay");
        assertThat(Handle.of("a", "b", 99_999).value()).isEqualTo("a.b.99999@flowpay");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 100_000})
    void refusesANumberThatIsNotFiveDigits(int number) {
        assertThatIllegalArgumentException().isThrownBy(() -> Handle.of("lucky", "comet", number));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "Lucky.comet.04217@flowpay",
                "lucky-comet@flowpay",
                "ab@flowpay",
                "lucky.comet.04217@other",
                "abcdefghijklmnopqrstuvwxyz1234567@flowpay"
            })
    void refusesAnythingOutsideTheFormat(String value) {
        assertThatIllegalArgumentException().isThrownBy(() -> new Handle(value));
    }

    @Test
    void acceptsTheLongestFormat() {
        assertThat(new Handle("abcdefghijklmnopqrstuvwxyz123456@flowpay").value()).hasSize(40);
    }
}
