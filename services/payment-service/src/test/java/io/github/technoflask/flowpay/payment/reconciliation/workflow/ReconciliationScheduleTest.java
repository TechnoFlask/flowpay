package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconciliationProperties;
import io.temporal.api.enums.v1.ScheduleOverlapPolicy;
import io.temporal.client.schedules.Schedule;
import io.temporal.client.schedules.ScheduleActionStartWorkflow;
import java.time.Duration;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/** The nightly Schedule (S-24.4, S-24.7, S-24.8) as registered with Temporal. */
class ReconciliationScheduleTest {

    @Test
    void runsAtTwoInTheMorningIndiaTimeAndSkipsOverlaps() {
        Schedule schedule =
                ReconciliationSchedule.schedule(
                        new ReconciliationProperties(ZoneId.of("Asia/Kolkata"), "0 2 * * *", true));

        assertThat(schedule.getSpec().getCronExpressions()).containsExactly("0 2 * * *");
        assertThat(schedule.getSpec().getTimeZoneName()).isEqualTo("Asia/Kolkata");
        assertThat(schedule.getPolicy().getOverlap())
                .isEqualTo(ScheduleOverlapPolicy.SCHEDULE_OVERLAP_POLICY_SKIP);
        assertThat(schedule.getPolicy().getCatchupWindow()).isEqualTo(Duration.ofDays(1));
        assertThat(((ScheduleActionStartWorkflow) schedule.getAction()).getWorkflowType())
                .isEqualTo("NightlyReconciliationWorkflow");
    }
}
