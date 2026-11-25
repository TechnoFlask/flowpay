package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconciliationProperties;
import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.api.enums.v1.ScheduleOverlapPolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.schedules.Schedule;
import io.temporal.client.schedules.ScheduleActionStartWorkflow;
import io.temporal.client.schedules.ScheduleAlreadyRunningException;
import io.temporal.client.schedules.ScheduleClient;
import io.temporal.client.schedules.ScheduleClientOptions;
import io.temporal.client.schedules.ScheduleOptions;
import io.temporal.client.schedules.SchedulePolicy;
import io.temporal.client.schedules.ScheduleSpec;
import io.temporal.client.schedules.ScheduleUpdate;
import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * Registers the nightly Temporal Schedule at startup (S-24.7), or updates it to this configuration
 * if it exists. The Schedule fires on Temporal's server, so a worker that is down delays a run
 * rather than losing it; a firing the server itself missed runs within the catch-up window. A
 * failure to register is alerted and doesn't stop the service: the dead man's switch notices the
 * runs that don't happen.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class ReconciliationSchedule implements ApplicationRunner {

    /** A missed firing still runs if the server comes back within this. */
    static final Duration CATCH_UP = Duration.ofDays(1);

    private final WorkflowClient client;
    private final ReconciliationProperties properties;

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.scheduleEnabled()) {
            log.info("The nightly reconciliation schedule is disabled");
            return;
        }
        try {
            register();
        } catch (RuntimeException e) {
            log.error(
                    Alerts.ALERT,
                    "Couldn't register the nightly reconciliation schedule {}: {}",
                    NightlyReconciliationWorkflow.SCHEDULE_ID,
                    e.getMessage(),
                    e);
        }
    }

    private void register() {
        ScheduleClient schedules =
                ScheduleClient.newInstance(
                        client.getWorkflowServiceStubs(),
                        ScheduleClientOptions.newBuilder()
                                .setNamespace(client.getOptions().getNamespace())
                                .build());
        Schedule schedule = schedule(properties);
        try {
            schedules.createSchedule(
                    NightlyReconciliationWorkflow.SCHEDULE_ID,
                    schedule,
                    ScheduleOptions.newBuilder().build());
            log.info("Registered the nightly reconciliation schedule ({})", properties.runAt());
        } catch (ScheduleAlreadyRunningException e) {
            schedules
                    .getHandle(NightlyReconciliationWorkflow.SCHEDULE_ID)
                    .update(input -> new ScheduleUpdate(schedule));
            log.info("Updated the nightly reconciliation schedule ({})", properties.runAt());
        }
    }

    /** At {@code runAt} in the zone; a run still going when the next fires makes it skip. */
    static Schedule schedule(ReconciliationProperties properties) {
        String zone = properties.zone().getId();
        return Schedule.newBuilder()
                .setAction(
                        ScheduleActionStartWorkflow.newBuilder()
                                .setWorkflowType(NightlyReconciliationWorkflow.class)
                                .setArguments(zone)
                                .setOptions(
                                        WorkflowOptions.newBuilder()
                                                .setWorkflowId(
                                                        NightlyReconciliationWorkflow.SCHEDULE_ID)
                                                .setTaskQueue(ReconciliationWorkflow.TASK_QUEUE)
                                                .build())
                                .build())
                .setSpec(
                        ScheduleSpec.newBuilder()
                                .setCronExpressions(List.of(properties.runAt()))
                                .setTimeZoneName(zone)
                                .build())
                .setPolicy(
                        SchedulePolicy.newBuilder()
                                .setOverlap(ScheduleOverlapPolicy.SCHEDULE_OVERLAP_POLICY_SKIP)
                                .setCatchupWindow(CATCH_UP)
                                .build())
                .build();
    }
}
