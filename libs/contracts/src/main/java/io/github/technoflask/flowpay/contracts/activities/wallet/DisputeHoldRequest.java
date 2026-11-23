package io.github.technoflask.flowpay.contracts.activities.wallet;

/**
 * Input of {@code ReleaseDisputeHold} v1 and {@code ForfeitDisputeHold} v1. No amount: what moves
 * is what was held.
 *
 * @param disputeId the dispute whose hold ends
 */
public record DisputeHoldRequest(String disputeId) {}
