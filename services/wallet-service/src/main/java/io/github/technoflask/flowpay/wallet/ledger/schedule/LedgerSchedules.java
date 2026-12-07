package io.github.technoflask.flowpay.wallet.ledger.schedule;

import io.github.technoflask.flowpay.platform.schedule.FixedDelaySchedule;
import io.github.technoflask.flowpay.wallet.ledger.usecase.ReconcileLedger;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Runs {@link ReconcileLedger} every {@code flowpay.ledger.reconciliation.interval} (an hour unless
 * set). Every replica runs it; the checks are idempotent, so two at once record each discrepancy
 * once.
 */
@Configuration(proxyBeanMethods = false)
class LedgerSchedules {

    @Bean
    FixedDelaySchedule ledgerReconciliationSchedule(
            ReconcileLedger reconcileLedger,
            @Value("${flowpay.ledger.reconciliation.interval:1h}") Duration interval) {
        return new FixedDelaySchedule(
                "ledger-reconciliation", reconcileLedger::reconcile, interval);
    }
}
