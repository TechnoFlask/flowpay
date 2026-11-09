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
        assertThat(Decision.conceal("NOT_OWNER").exposure()).isEqualTo(Exposure.CONCEAL);
        assertThat(Decision.forbid("WALLET_FROZEN").exposure()).isEqualTo(Exposure.FORBID);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(
            strings = {
                "",
                "Not owner",
                "not_owner",
                "not-owner",
                "NOT-OWNER",
                "_FROZEN",
                "FROZEN_",
                "NOT__OWNER",
                "1_FROZEN"
            })
    void reasonMustBeUpperSnakeCase(String reason) {
        assertThatThrownBy(() -> Decision.forbid(reason))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
