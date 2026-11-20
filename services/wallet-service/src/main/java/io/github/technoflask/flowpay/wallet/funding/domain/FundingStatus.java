package io.github.technoflask.flowpay.wallet.funding.domain;

/**
 * Same values as {@code ck_funding_status}. PENDING settles once, into one of the other three.
 * PENDING and COMPLETED count towards the Funding Limit; only PENDING adds to the Balance Cap
 * check, since a COMPLETED Funding's money is already in the balance.
 */
public enum FundingStatus {
    PENDING,
    COMPLETED,
    DECLINED,
    CANCELLED
}
