package io.github.technoflask.flowpay.wallet.funding.domain;

/**
 * Why a Funding was Declined. Same values as {@code ck_funding_decline_reason}, and the problem
 * code its owner sees: a Funding has no counterparty to hide anything from.
 */
public enum FundingDeclineReason {
    /** The Wallet would hold more than its Balance Cap (#37). */
    WALLET_BALANCE_CAP_EXCEEDED,
    /** The Wallet is FROZEN or CLOSED. */
    WALLET_NOT_OPEN
}
