package io.github.technoflask.flowpay.payment.reconciliation.usecase;

import java.time.ZoneId;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param zone the zone a reconciliation day is a calendar day in (S-24.8): ops reads the report in
 *     India time. Configuration, so the code isn't tied to India
 * @param runAt when the nightly run starts, a cron expression in {@code zone}: 02:00, two hours
 *     after the day ends, so nearly everything in flight has settled (S-24.4)
 * @param scheduleEnabled whether the service registers the nightly Temporal Schedule at startup.
 *     Off in tests: Temporal's in-process test server has no Schedules
 */
@ConfigurationProperties("flowpay.reconciliation")
public record ReconciliationProperties(
        @DefaultValue("Asia/Kolkata") ZoneId zone,
        @DefaultValue("0 2 * * *") String runAt,
        @DefaultValue("true") boolean scheduleEnabled) {}
