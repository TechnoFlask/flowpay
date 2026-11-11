package io.github.technoflask.flowpay.wallet.funding.domain;

/**
 * Same values as {@code ck_funding_status}. No Pending: a Funding is decided in one transaction.
 */
public enum FundingStatus {
    COMPLETED,
    DECLINED
}
