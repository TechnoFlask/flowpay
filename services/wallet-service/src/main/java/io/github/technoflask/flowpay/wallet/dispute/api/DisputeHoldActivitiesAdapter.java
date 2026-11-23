package io.github.technoflask.flowpay.wallet.dispute.api;

import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.DisputeHoldResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.HoldForDisputeRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivityFailures;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHold;
import io.github.technoflask.flowpay.wallet.dispute.usecase.DisputeHoldConflictException;
import io.github.technoflask.flowpay.wallet.dispute.usecase.DisputeHoldMismatchException;
import io.github.technoflask.flowpay.wallet.dispute.usecase.DisputeHoldNotFoundException;
import io.github.technoflask.flowpay.wallet.dispute.usecase.HoldForDispute;
import io.github.technoflask.flowpay.wallet.dispute.usecase.ResolveDisputeHold;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundingNotFoundException;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.ActivityImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * wallet-service's side of {@link DisputeHoldActivities}: maps each request to its use case and the
 * hold back. Idempotency on the dispute id lives in the use cases, so a retried activity gets the
 * first run's answer.
 *
 * <p>A broken invariant (an unknown top-up or hold, a request that contradicts the Funding or the
 * stored hold, a release of a forfeited hold, a request that can't describe a hold) is a
 * non-retryable {@link ApplicationFailure}, typed from {@link WalletActivityFailures}. Anything
 * else (the database unreachable, a lock timeout) propagates, and Temporal retries it.
 */
@Component
@ActivityImpl(taskQueues = WalletActivities.TASK_QUEUE)
@RequiredArgsConstructor
@Slf4j
public class DisputeHoldActivitiesAdapter implements DisputeHoldActivities {

    private final HoldForDispute holdForDispute;
    private final ResolveDisputeHold resolveDisputeHold;

    @Override
    public DisputeHoldResult holdForDispute(HoldForDisputeRequest request) {
        try {
            return result(
                    holdForDispute.hold(request.disputeId(), request.topUpId(), amountOf(request)));
        } catch (FundingNotFoundException e) {
            throw failure(e, WalletActivityFailures.FUNDING_NOT_FOUND);
        } catch (DisputeHoldMismatchException e) {
            throw failure(e, WalletActivityFailures.DISPUTE_HOLD_MISMATCH);
        } catch (IllegalArgumentException e) {
            throw failure(e, WalletActivityFailures.INVALID_DISPUTE_HOLD_REQUEST);
        }
    }

    @Override
    public DisputeHoldResult releaseDisputeHold(DisputeHoldRequest request) {
        try {
            return result(resolveDisputeHold.release(request.disputeId()));
        } catch (DisputeHoldNotFoundException e) {
            throw failure(e, WalletActivityFailures.DISPUTE_HOLD_NOT_FOUND);
        } catch (DisputeHoldConflictException e) {
            throw failure(e, WalletActivityFailures.DISPUTE_HOLD_CONFLICT);
        }
    }

    @Override
    public DisputeHoldResult forfeitDisputeHold(DisputeHoldRequest request) {
        try {
            return result(resolveDisputeHold.forfeit(request.disputeId()));
        } catch (DisputeHoldNotFoundException e) {
            throw failure(e, WalletActivityFailures.DISPUTE_HOLD_NOT_FOUND);
        } catch (DisputeHoldConflictException e) {
            throw failure(e, WalletActivityFailures.DISPUTE_HOLD_CONFLICT);
        }
    }

    /**
     * @throws IllegalArgumentException if the currency is unknown or the amount doesn't parse
     */
    private static Money amountOf(HoldForDisputeRequest request) {
        return Money.parse(request.amount(), Currency.valueOf(request.currency()));
    }

    private static DisputeHoldResult result(DisputeHold hold) {
        return new DisputeHoldResult(
                hold.heldAmount().toPlainString(), hold.heldAmount().currency().name());
    }

    private static ApplicationFailure failure(RuntimeException cause, String type) {
        log.warn("Dispute hold activity failed, not retryable ({}): {}", type, cause.getMessage());
        return ApplicationFailure.newNonRetryableFailureWithCause(cause.getMessage(), type, cause);
    }
}
