package io.github.technoflask.flowpay.payment.dispute.domain;

import static io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus.DROPPED;
import static io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus.INQUIRY;
import static io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus.LOST;
import static io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus.OPEN;
import static io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus.WON;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** S-22.6's status table, with S-22.5's late win. */
class DisputeStatusTest {

    @Test
    void movesOnlyAlongTheMap() {
        assertThat(allowedFrom(INQUIRY)).containsExactlyInAnyOrder(OPEN, DROPPED);
        assertThat(allowedFrom(OPEN)).containsExactlyInAnyOrder(WON, LOST);
        assertThat(allowedFrom(LOST)).containsExactly(WON);
        assertThat(allowedFrom(WON)).isEmpty();
        assertThat(allowedFrom(DROPPED)).isEmpty();
    }

    /** LOST is closed although a late win can still leave it. */
    @Test
    void wonLostAndDroppedAreClosed() {
        assertThat(EnumSet.allOf(DisputeStatus.class).stream().filter(DisputeStatus::isClosed))
                .containsExactlyInAnyOrder(WON, LOST, DROPPED);
    }

    private static Set<DisputeStatus> allowedFrom(DisputeStatus from) {
        Set<DisputeStatus> allowed = EnumSet.noneOf(DisputeStatus.class);
        for (DisputeStatus to : DisputeStatus.values()) {
            if (from.canMoveTo(to)) {
                allowed.add(to);
            }
        }
        return allowed;
    }
}
