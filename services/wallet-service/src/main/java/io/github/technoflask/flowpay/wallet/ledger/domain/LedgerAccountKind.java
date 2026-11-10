package io.github.technoflask.flowpay.wallet.ledger.domain;

/** Same values as {@code ck_ledger_account_kind}. M3 adds {@code POT}, a Customer kind. */
public enum LedgerAccountKind {
    /** A Wallet's spendable money; exactly one per Wallet, created with it. */
    MAIN_BALANCE(true),
    /** System: the other side of every Funding, one per currency. May go negative. */
    FUNDING_CLEARING(false);

    private final boolean customer;

    LedgerAccountKind(boolean customer) {
        this.customer = customer;
    }

    /** A Customer kind belongs to a Wallet and never goes negative; a System kind has no Wallet. */
    public boolean isCustomer() {
        return customer;
    }
}
