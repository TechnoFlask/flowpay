package io.github.technoflask.flowpay.contracts.activities.wallet;

/**
 * The types of the non-retryable failures {@link WalletActivities} throw, so a workflow can tell
 * them apart ({@code ApplicationFailure.getType()}). Each is a broken invariant, not a business
 * outcome (those come back as result values) and not a transient fault (those Temporal retries):
 * retrying would only fail again, so the workflow refunds if the card was charged, and alerts.
 */
public final class WalletActivityFailures {

    /** No Funding has the top-up id, though one should: a forged caller, lost data, misrouting. */
    public static final String FUNDING_NOT_FOUND = "FundingNotFound";

    /** The top-up id already keys a Funding for another Wallet or amount: not a genuine retry. */
    public static final String FUNDING_MISMATCH = "FundingMismatch";

    /**
     * FundWallet was called for a Funding already cancelled. The workflow cancels only after Stripe
     * confirmed the PaymentIntent cancelled, so this is a workflow bug or an out-of-order delivery.
     * No money moved; the workflow refunds if a charge exists, and alerts.
     */
    public static final String FUNDING_CANCELLED = "FundingCancelled";

    /** The request can't describe a Funding: an amount or currency that doesn't parse or fit. */
    public static final String INVALID_FUNDING_REQUEST = "InvalidFundingRequest";

    /**
     * HoldForDispute contradicts what wallet-service knows: the top-up's Funding isn't Completed,
     * the amount is in another currency or more than was funded, or the dispute id already holds
     * for another top-up or amount. No money moved.
     */
    public static final String DISPUTE_HOLD_MISMATCH = "DisputeHoldMismatch";

    /** Release or forfeit of a dispute that has no hold: the hold always runs first. */
    public static final String DISPUTE_HOLD_NOT_FOUND = "DisputeHoldNotFound";

    /** Release of a forfeited hold, or forfeit of a released one. No money moved. */
    public static final String DISPUTE_HOLD_CONFLICT = "DisputeHoldConflict";

    /** The request can't describe a hold: a dispute id, amount or currency that doesn't fit. */
    public static final String INVALID_DISPUTE_HOLD_REQUEST = "InvalidDisputeHoldRequest";

    private WalletActivityFailures() {}
}
