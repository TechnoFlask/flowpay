package io.github.technoflask.flowpay.reporting.flow.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.reporting.flow.domain.Flow;
import org.junit.jupiter.api.Test;

class FlowFactRepositoryTest {

    /** The stored codes: changing one changes what every existing row means. */
    @Test
    void theCodesAreTheStoredOnes() {
        assertThat(FlowFactRepository.code(Flow.FUNDING)).isEqualTo((short) 1);
        assertThat(FlowFactRepository.code(Flow.TRANSFER)).isEqualTo((short) 2);
    }
}
