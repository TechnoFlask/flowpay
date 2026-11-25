package io.github.technoflask.flowpay.wallet.ledger.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Same values as {@code ck_ledger_account_kind}. */
@Getter
@RequiredArgsConstructor
public enum LedgerAccountKind {
    /** A Wallet's spendable money; exactly one per Wallet, created with it. */
    MAIN_BALANCE(true),
    /**
     * Money a dispute holds back from the Main Balance until the dispute is decided; exactly one
     * per Wallet, created with it. Counts toward the Balance Cap like every Customer kind.
     */
    DISPUTED(true),
    /** System: the other side of every Funding, one per currency. May go negative. */
    FUNDING_CLEARING(false);

    /** A Customer kind belongs to a Wallet and never goes negative; a System kind has no Wallet. */
    private final boolean customer;
}
