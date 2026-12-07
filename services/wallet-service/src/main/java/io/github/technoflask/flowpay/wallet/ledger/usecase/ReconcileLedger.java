package io.github.technoflask.flowpay.wallet.ledger.usecase;

import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.ledger.persistence.LedgerDiscrepancyRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Checks the ledger's stored numbers against each other and records every disagreement in {@code
 * ledger_discrepancy}. It never corrects anything: a correction would destroy the evidence, so a
 * human reads the open rows (and the metric that counts them) and resolves each.
 *
 * <p>Three checks, each its own statement: every account's balance equals the sum of its Postings
 * (the stored balance is a second copy of the truth, kept for the hot path); every Journal Entry
 * sums to zero; every currency's balances together sum to zero.
 *
 * <p>No transaction of its own: each check reads its own consistent snapshot, and none needs the
 * others'. A check that fails is logged by the schedule, and the next run tries again.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class ReconcileLedger {

    private final LedgerDiscrepancyRepository discrepancies;
    private final Clock clock;

    /**
     * @return how many new discrepancies this run recorded
     */
    public int reconcile() {
        Instant now = Timestamps.now(clock);
        int balances = discrepancies.recordAccountBalanceMismatches(now);
        int entries = discrepancies.recordUnbalancedJournalEntries(now);
        int ledger = discrepancies.recordLedgerNotZero(now);
        int found = balances + entries + ledger;
        if (found > 0) {
            log.error(
                    "Ledger reconciliation found {} new discrepancies: {} account balances, {}"
                            + " unbalanced Journal Entries, {} non-zero ledger",
                    found,
                    balances,
                    entries,
                    ledger);
        } else {
            log.debug("Ledger reconciliation found nothing new");
        }
        return found;
    }
}
