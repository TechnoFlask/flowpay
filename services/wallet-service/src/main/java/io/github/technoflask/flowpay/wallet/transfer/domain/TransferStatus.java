package io.github.technoflask.flowpay.wallet.transfer.domain;

/**
 * Same values as {@code ck_transfer_status}. No Pending: a Transfer is decided in one transaction.
 */
public enum TransferStatus {
    COMPLETED,
    DECLINED
}
