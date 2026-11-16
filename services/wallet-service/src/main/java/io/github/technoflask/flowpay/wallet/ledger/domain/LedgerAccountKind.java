package io.github.technoflask.flowpay.wallet.ledger.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Same values as {@code ck_ledger_account_kind}. M3 adds {@code POT}, a Customer kind. */
@Getter
@RequiredArgsConstructor
public enum LedgerAccountKind {
    /** A Wallet's spendable money; exactly one per Wallet, created with it. */
    MAIN_BALANCE(true),
    /** System: the other side of every Funding, one per currency. May go negative. */
    FUNDING_CLEARING(false);

    /** A Customer kind belongs to a Wallet and never goes negative; a System kind has no Wallet. */
    private final boolean customer;
}
