package io.github.technoflask.flowpay.wallet.transfer.domain;

import lombok.RequiredArgsConstructor;

/**
 * Why a Transfer was Declined, precisely: the values of {@code ck_transfer_decline_reason}, kept
 * for audit. The sender sees these only through {@link SenderDecline}, which hides every reason on
 * the recipient's side behind one code. The recipient is never told.
 */
@RequiredArgsConstructor
public enum TransferDeclineReason {
    /** The sender's Wallet is FROZEN or CLOSED. */
    WALLET_SENDER_NOT_OPEN(false),
    /** The sender's Main Balance is less than the amount. */
    WALLET_INSUFFICIENT_MAIN_BALANCE(false),
    /** The amount is above the sender's Transfer Maximum. */
    WALLET_TRANSFER_MAXIMUM_EXCEEDED(true),
    /** The sender would pass their Outflow Limit in the Limit Window. */
    WALLET_OUTFLOW_LIMIT_EXCEEDED(true),
    /** The recipient's Wallet is FROZEN or CLOSED. */
    WALLET_RECIPIENT_NOT_OPEN(false),
    /** The recipient would pass their Inflow Limit in the Limit Window. */
    WALLET_INFLOW_LIMIT_EXCEEDED(true),
    /** The recipient's Wallet would hold more than its Balance Cap. */
    WALLET_BALANCE_CAP_EXCEEDED(true);

    private final boolean limit;

    /** Whether a Limit declined it, so the Transfer records the Limit's value at the time. */
    public boolean isLimit() {
        return limit;
    }
}
