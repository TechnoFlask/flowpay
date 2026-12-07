package io.github.technoflask.flowpay.wallet.dispute.api;

import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.HoldForDisputeRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivityFailures;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHold;
import io.github.technoflask.flowpay.wallet.dispute.usecase.HoldForDispute;
import io.github.technoflask.flowpay.wallet.dispute.usecase.ResolveDisputeHold;
import io.github.technoflask.flowpay.wallet.dispute.usecase.exception.DisputeHoldConflictException;
import io.github.technoflask.flowpay.wallet.dispute.usecase.exception.DisputeHoldMismatchException;
import io.github.technoflask.flowpay.wallet.dispute.usecase.exception.DisputeHoldNotFoundException;
import io.github.technoflask.flowpay.wallet.funding.protocol.FundingNotFoundException;
import io.github.technoflask.flowpay.wallet.shared.temporal.ActivityRequests;
import io.github.technoflask.flowpay.wallet.shared.temporal.NonRetryable;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.ActivityImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * wallet-service's side of {@link DisputeHoldActivities}: maps each request to its use case and the
 * hold back. Idempotency on the dispute id lives in the use cases, so a retried activity gets the
 * first run's answer.
 *
 * <p>A broken invariant (an unknown top-up or hold, a request that contradicts the Funding or the
 * stored hold, a release of a forfeited hold, a request that can't describe a hold) is a
 * non-retryable {@link ApplicationFailure}, typed from {@link WalletActivityFailures}. A request
 * that can't describe a hold is caught only while it is read, before the use case runs. Anything
 * else (the database unreachable, a lock timeout, a bug inside the use case) propagates, and
 * Temporal retries it.
 */
@Component
@ActivityImpl(taskQueues = WalletActivities.TASK_QUEUE)
@RequiredArgsConstructor
public class DisputeHoldActivitiesAdapter implements DisputeHoldActivities {

    private final HoldForDispute holdForDispute;
    private final ResolveDisputeHold resolveDisputeHold;

    @Override
    public DisputeHoldResult holdForDispute(HoldForDisputeRequest request) {
        String disputeId =
                ActivityRequests.parse(
                        () -> DisputeHold.checkedDisputeId(request.disputeId()),
                        WalletActivityFailures.INVALID_DISPUTE_HOLD_REQUEST);
        Money disputed =
                ActivityRequests.parse(
                        () -> ActivityRequests.positiveAmount(request.amount(), request.currency()),
                        WalletActivityFailures.INVALID_DISPUTE_HOLD_REQUEST);
        try {
            return result(holdForDispute.hold(disputeId, request.topUpId(), disputed));
        } catch (FundingNotFoundException e) {
            throw NonRetryable.failure(e, WalletActivityFailures.FUNDING_NOT_FOUND);
        } catch (DisputeHoldMismatchException e) {
            throw NonRetryable.failure(e, WalletActivityFailures.DISPUTE_HOLD_MISMATCH);
        }
    }

    @Override
    public DisputeHoldResult releaseDisputeHold(DisputeHoldRequest request) {
        try {
            return result(resolveDisputeHold.release(request.disputeId()));
        } catch (DisputeHoldNotFoundException e) {
            throw NonRetryable.failure(e, WalletActivityFailures.DISPUTE_HOLD_NOT_FOUND);
        } catch (DisputeHoldConflictException e) {
            throw NonRetryable.failure(e, WalletActivityFailures.DISPUTE_HOLD_CONFLICT);
        }
    }

    @Override
    public DisputeHoldResult forfeitDisputeHold(DisputeHoldRequest request) {
        try {
            return result(resolveDisputeHold.forfeit(request.disputeId()));
        } catch (DisputeHoldNotFoundException e) {
            throw NonRetryable.failure(e, WalletActivityFailures.DISPUTE_HOLD_NOT_FOUND);
        } catch (DisputeHoldConflictException e) {
            throw NonRetryable.failure(e, WalletActivityFailures.DISPUTE_HOLD_CONFLICT);
        }
    }

    private static DisputeHoldResult result(DisputeHold hold) {
        return new DisputeHoldResult(
                hold.heldAmount().toPlainString(), hold.heldAmount().currency().name());
    }
}
