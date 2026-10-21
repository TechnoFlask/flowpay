package io.github.technoflask.flowpay.platform.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.platform.authz.Decision.Exposure;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class DecisionTest {

    @Test
    void concealAndForbidSetTheExposure() {
        assertThat(Decision.conceal("not-owner").exposure()).isEqualTo(Exposure.CONCEAL);
        assertThat(Decision.forbid("wallet-frozen").exposure()).isEqualTo(Exposure.FORBID);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "Not owner", "not_owner", "-frozen", "frozen-"})
    void reasonMustBeKebabCase(String reason) {
        assertThatThrownBy(() -> Decision.forbid(reason))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
