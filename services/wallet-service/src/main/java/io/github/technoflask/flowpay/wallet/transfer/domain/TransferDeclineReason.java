package io.github.technoflask.flowpay.wallet.transfer.domain;

/**
 * Why a Transfer was Declined, precisely: the values of {@code ck_transfer_decline_reason}, kept
 * for audit. The sender sees these only through {@link SenderDecline}, which hides every reason on
 * the recipient's side behind one code. The recipient is never told.
 */
public enum TransferDeclineReason {
    /** The sender's Wallet is FROZEN or CLOSED. */
    WALLET_SENDER_NOT_OPEN(Side.SENDER, false),
    /** The sender's Main Balance is less than the amount. */
    WALLET_INSUFFICIENT_MAIN_BALANCE(Side.SENDER, false),
    /** The amount is above the sender's Transfer Maximum (#37). */
    WALLET_TRANSFER_MAXIMUM_EXCEEDED(Side.SENDER, true),
    /** The sender would pass their Outflow Limit in the Limit Window (#37). */
    WALLET_OUTFLOW_LIMIT_EXCEEDED(Side.SENDER, true),
    /** The recipient's Wallet is FROZEN or CLOSED. */
    WALLET_RECIPIENT_NOT_OPEN(Side.RECIPIENT, false),
    /** The recipient would pass their Inflow Limit in the Limit Window (#37). */
    WALLET_INFLOW_LIMIT_EXCEEDED(Side.RECIPIENT, true),
    /** The recipient's Wallet would hold more than its Balance Cap (#37). */
    WALLET_BALANCE_CAP_EXCEEDED(Side.RECIPIENT, true);

    /** Whose state or Limit the reason is about. */
    public enum Side {
        SENDER,
        RECIPIENT
    }

    private final Side side;
    private final boolean limit;

    TransferDeclineReason(Side side, boolean limit) {
        this.side = side;
        this.limit = limit;
    }

    public Side side() {
        return side;
    }

    /** Whether a Limit declined it, so the Transfer records the Limit's value at the time. */
    public boolean isLimit() {
        return limit;
    }
}
