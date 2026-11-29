package io.github.technoflask.flowpay.reporting.stock.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DisputeStatusTest {

    @Test
    void aWinOutranksALossWhichOutranksAnOpenDispute() {
        assertThat(DisputeStatus.WON.getRank()).isGreaterThan(DisputeStatus.LOST.getRank());
        assertThat(DisputeStatus.LOST.getRank()).isGreaterThan(DisputeStatus.OPEN.getRank());
    }
}
