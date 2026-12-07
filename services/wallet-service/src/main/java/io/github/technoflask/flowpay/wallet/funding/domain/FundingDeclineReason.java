package io.github.technoflask.flowpay.wallet.funding.domain;

/**
 * Why a Funding was Declined. Same values as {@code ck_funding_decline_reason}, and the code its
 * owner and payment-service see: a Funding has no counterparty to hide anything from.
 */
public enum FundingDeclineReason {
    /** A single top-up above the tier's Funding Maximum. */
    WALLET_FUNDING_MAXIMUM_EXCEEDED,
    /** The Wallet's Fundings in the Limit Window would pass the tier's Funding Limit. */
    WALLET_FUNDING_LIMIT_EXCEEDED,
    /** The Wallet would hold more than its Balance Cap. */
    WALLET_BALANCE_CAP_EXCEEDED,
    /** The Wallet is FROZEN or CLOSED. */
    WALLET_NOT_OPEN;

    /**
     * Whether a Limit refused it, so the decline records that Limit's value. A switch, so a new
     * reason has to answer this instead of defaulting.
     */
    public boolean isLimit() {
        return switch (this) {
            case WALLET_FUNDING_MAXIMUM_EXCEEDED,
                    WALLET_FUNDING_LIMIT_EXCEEDED,
                    WALLET_BALANCE_CAP_EXCEEDED ->
                    true;
            case WALLET_NOT_OPEN -> false;
        };
    }

    /**
     * The code its owner, the events and payment-service see. Spelled out, so renaming a constant
     * never changes a wire, and a new reason breaks the build until it is given one.
     */
    public String code() {
        return switch (this) {
            case WALLET_FUNDING_MAXIMUM_EXCEEDED -> "WALLET_FUNDING_MAXIMUM_EXCEEDED";
            case WALLET_FUNDING_LIMIT_EXCEEDED -> "WALLET_FUNDING_LIMIT_EXCEEDED";
            case WALLET_BALANCE_CAP_EXCEEDED -> "WALLET_BALANCE_CAP_EXCEEDED";
            case WALLET_NOT_OPEN -> "WALLET_NOT_OPEN";
        };
    }
}
