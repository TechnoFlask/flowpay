package io.github.technoflask.flowpay.reporting.stock.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

class DisputeStatusTest {

    /** The stored ranks: changing one changes what every existing row means. */
    @Test
    void theRanksAreTheStoredOnes() {
        assertThat(DisputeStatus.OPEN.getRank()).isEqualTo(1);
        assertThat(DisputeStatus.LOST.getRank()).isEqualTo(2);
        assertThat(DisputeStatus.WON.getRank()).isEqualTo(3);
    }

    @Test
    void aWinOutranksALossWhichOutranksAnOpenDispute() {
        assertThat(DisputeStatus.WON.getRank()).isGreaterThan(DisputeStatus.LOST.getRank());
        assertThat(DisputeStatus.LOST.getRank()).isGreaterThan(DisputeStatus.OPEN.getRank());
    }

    @ParameterizedTest
    @EnumSource(DisputeStatus.class)
    void aRankReadsBackAsItsStatus(DisputeStatus status) {
        assertThat(DisputeStatus.ofRank(status.getRank())).isEqualTo(status);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 4, -1})
    void noOtherRankIsAStatus(int rank) {
        assertThatThrownBy(() -> DisputeStatus.ofRank(rank))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
