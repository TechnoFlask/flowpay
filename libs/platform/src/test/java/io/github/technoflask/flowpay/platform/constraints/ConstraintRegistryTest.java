package io.github.technoflask.flowpay.platform.constraints;

import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.EXPECTED;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.INVARIANT_BREACH;
import static io.github.technoflask.flowpay.platform.constraints.ConstraintCategory.VALIDATION_GAP;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;

class ConstraintRegistryTest {

    private final ConstraintRegistry registry =
            ConstraintRegistry.of(Map.of("uq_open", EXPECTED, "ck_name_length", VALIDATION_GAP));

    @Test
    void registeredConstraintsHaveTheirCategory() {
        assertThat(registry.categoryOf("uq_open")).isEqualTo(EXPECTED);
        assertThat(registry.categoryOf("ck_name_length")).isEqualTo(VALIDATION_GAP);
    }

    @Test
    void unregisteredConstraintsAreInvariantBreaches() {
        // ADR-0007: a new, unmapped constraint fails loudly.
        assertThat(registry.categoryOf("ck_new")).isEqualTo(INVARIANT_BREACH);
        assertThat(registry.categoryOf(null)).isEqualTo(INVARIANT_BREACH);
        assertThat(ConstraintRegistry.empty().categoryOf("uq_open")).isEqualTo(INVARIANT_BREACH);
    }

    @Test
    void namesMustFollowThePrefixConvention() {
        // pk_, uq_, ck_, fk_, trg_ (ADR-0007), so a Postgres default name like t_pkey is a typo.
        assertThatThrownBy(() -> ConstraintRegistry.of(Map.of("kyc_application_pkey", EXPECTED)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
