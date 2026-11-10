package io.github.technoflask.flowpay.wallet.wallet.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The same rule as {@code ck_limit_tier_name}. */
class LimitTierNameTest {

    @ParameterizedTest
    @ValueSource(strings = {"REGULAR", "AB", "FULL_KYC", "ABCDEFGHIJKLMNOPQRSTUVWXYZ_ABCDE"})
    void acceptsUpperCaseNames(String name) {
        assertThat(new LimitTierName(name).value()).isEqualTo(name);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "regular",
                "A",
                "_REGULAR",
                "TIER1",
                "FULL-KYC",
                "ABCDEFGHIJKLMNOPQRSTUVWXYZ_ABCDEF"
            })
    void refusesAnythingOutsideTheFormat(String name) {
        assertThatIllegalArgumentException().isThrownBy(() -> new LimitTierName(name));
    }

    @Test
    void regularIsTheSeededTier() {
        assertThat(LimitTierName.REGULAR.value()).isEqualTo("REGULAR");
    }
}
