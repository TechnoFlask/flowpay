package io.github.technoflask.flowpay.wallet.wallet.domain;

/**
 * Whether a Wallet can move money. Same values as {@code ck_wallet_status}. A Wallet is provisioned
 * OPEN; nothing changes it in M2 (the transitions arrive with that feature).
 */
public enum WalletStatus {
    /** Sends, receives and is Funded. */
    OPEN,
    /** Blocks sending, receiving and Funding; can return to OPEN. */
    FROZEN,
    /** Final, and only for an empty Wallet; blocks all money movement. */
    CLOSED;

    /** Whether the Wallet may send, receive or be Funded: only when OPEN. */
    public boolean movesMoney() {
        return this == OPEN;
    }
}
