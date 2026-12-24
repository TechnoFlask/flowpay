package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import io.github.technoflask.flowpay.payment.reconciliation.domain.Look;
import io.github.technoflask.flowpay.payment.reconciliation.usecase.ReconcileDay.Summary;
import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.workflow.Workflow;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.slf4j.Logger;

/**
 * What the reconciliation tells a human (S-24.6, S-24.7). Workflow code: the logger stays quiet
 * while it replays, so each alert goes out once.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ReconciliationAlerts {

    private static final Logger log = Workflow.getLogger(ReconciliationAlerts.class);

    /** At most this many mismatches are written out; the rest are in the table. */
    static final int LISTED = 20;

    static void finished(LocalDate day, Look look, Summary summary) {
        if (summary.mismatches().isEmpty()) {
            log.info(
                    "Reconciliation of {} ({} look): no mismatches; {} in flight, {} cleared",
                    day,
                    look,
                    summary.inFlight(),
                    summary.cleared());
            return;
        }
        log.error(
                Alerts.ALERT,
                "Reconciliation of {} ({} look): {} mismatches with Stripe; {} in flight, {}"
                        + " cleared. Look into each in reconciliation_finding (day {}) and resolve"
                        + " it there:\n{}",
                day,
                look,
                summary.mismatches().size(),
                summary.inFlight(),
                summary.cleared(),
                day,
                String.join("\n", summary.mismatches().stream().limit(LISTED).toList()));
    }

    /** Not an alert: the whole run is tried again. */
    static void willRetry(LocalDate day, Look look, int attempt, Throwable cause) {
        log.warn(
                "Reconciliation of {} ({} look) failed on attempt {}; it runs again: {}",
                day,
                look,
                attempt,
                cause.getMessage());
    }

    static void failed(LocalDate day, Look look, Throwable cause) {
        log.error(
                Alerts.ALERT,
                "Reconciliation of {} ({} look) gave up after its retries and is unfinished;"
                        + " nothing was cleared. {}: {}",
                day,
                look,
                look == Look.FIRST
                        ? "Tomorrow night's second look runs it again"
                        : "No look is left: run ReconciliationWorkflow for the day by hand once"
                                + " fixed",
                cause.getMessage());
    }
}
