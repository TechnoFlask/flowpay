package io.github.technoflask.flowpay.reporting.flow.domain;

/** The kinds of money movement reporting sums by day; each has its own fact table. */
public enum Flow {
    /** A pay-in: a Funding that completed, money arriving in a Wallet from outside. */
    FUNDING,
    /** A Transfer that completed, money moving between two Wallets. */
    TRANSFER
}
