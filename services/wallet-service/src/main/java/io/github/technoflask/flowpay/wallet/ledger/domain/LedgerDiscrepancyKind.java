package io.github.technoflask.flowpay.wallet.ledger.domain;

/**
 * What a reconciliation found wrong; same values as {@code ck_ledger_discrepancy_kind}. Each is
 * recorded, never corrected: a human resolves it.
 */
public enum LedgerDiscrepancyKind {
    /** A Ledger Account's stored balance differs from the sum of its Postings. */
    ACCOUNT_BALANCE,
    /** A Journal Entry's Postings don't sum to zero. */
    JOURNAL_ENTRY_UNBALANCED,
    /** All balances of one currency together don't sum to zero, as a closed ledger must. */
    LEDGER_NOT_ZERO
}
