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

    /** The request can't describe a Funding: an amount or currency that doesn't parse or fit. */
    public static final String INVALID_FUNDING_REQUEST = "InvalidFundingRequest";

    private WalletActivityFailures() {}
}
