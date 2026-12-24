package io.github.technoflask.flowpay.wallet.funding.api;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivityFailures;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.protocol.FundingNotFoundException;
import io.github.technoflask.flowpay.wallet.funding.usecase.CancelFunding;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundWallet;
import io.github.technoflask.flowpay.wallet.funding.usecase.OpenFunding;
import io.github.technoflask.flowpay.wallet.funding.usecase.exception.FundingMismatchException;
import io.github.technoflask.flowpay.wallet.shared.temporal.ActivityRequests;
import io.github.technoflask.flowpay.wallet.shared.temporal.NonRetryable;
import io.github.technoflask.flowpay.wallet.wallet.protocol.WalletNotProvisionedException;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.ActivityImpl;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * wallet-service's side of {@link WalletActivities}: maps each request to its use case and the
 * answer back. Idempotency on the top-up id lives in the use cases, so a retried activity gets the
 * first run's answer.
 *
 * <p>Three kinds of answer:
 *
 * <ul>
 *   <li>a business outcome (opened, completed, declined, cancelled) is a result value;
 *   <li>a broken invariant (an unknown top-up id, a retry with different input, a request that
 *       can't describe a Funding, a Funding asked to open or fund after it was cancelled) is a
 *       non-retryable {@link ApplicationFailure}, typed from {@link WalletActivityFailures}, since
 *       retrying would only fail again. A request that can't describe a Funding is caught only
 *       while it is read, before the use case runs;
 *   <li>anything else (the database unreachable, a lock timeout, a bug inside the use case)
 *       propagates, and Temporal retries it.
 * </ul>
 */
@Component
@ActivityImpl(taskQueues = WalletActivities.TASK_QUEUE)
@RequiredArgsConstructor
public class FundingActivitiesAdapter implements WalletActivities {

    private final OpenFunding openFunding;
    private final FundWallet fundWallet;
    private final CancelFunding cancelFunding;

    @Override
    public OpenFundingResult openFunding(OpenFundingRequest request) {
        Money amount =
                ActivityRequests.parse(
                        () -> ActivityRequests.positiveAmount(request.amount(), request.currency()),
                        WalletActivityFailures.INVALID_FUNDING_REQUEST);
        try {
            OpenFunding.Result result =
                    openFunding.open(request.topUpId(), request.customerId(), amount);
            return switch (result) {
                case OpenFunding.Opened _ -> OpenFundingResult.opened();
                case OpenFunding.Declined declined ->
                        OpenFundingResult.declined(declineCode(declined.funding()));
                case OpenFunding.Cancelled cancelled -> throw cancelledFailure(cancelled.funding());
            };
        } catch (WalletNotProvisionedException _) {
            return OpenFundingResult.declined(OpenFundingResult.WALLET_NOT_PROVISIONED);
        } catch (FundingMismatchException e) {
            throw NonRetryable.failure(e, WalletActivityFailures.FUNDING_MISMATCH);
        }
    }

    @Override
    public FundWalletResult fundWallet(FundWalletRequest request) {
        try {
            FundWallet.Result result = fundWallet.fund(request.topUpId());
            return switch (result) {
                case FundWallet.Completed _ -> FundWalletResult.completed();
                case FundWallet.Declined declined ->
                        FundWalletResult.declined(declineCode(declined.funding()));
                case FundWallet.Cancelled cancelled -> throw cancelledFailure(cancelled.funding());
            };
        } catch (FundingNotFoundException e) {
            throw NonRetryable.failure(e, WalletActivityFailures.FUNDING_NOT_FOUND);
        }
    }

    @Override
    public CancelFundingResult cancelFunding(CancelFundingRequest request) {
        try {
            Funding funding = cancelFunding.cancel(request.topUpId());
            return new CancelFundingResult(cancelOutcome(funding));
        } catch (FundingNotFoundException e) {
            throw NonRetryable.failure(e, WalletActivityFailures.FUNDING_NOT_FOUND);
        }
    }

    /** Where Cancel Funding left it: Cancelled now, or the outcome it had already settled to. */
    private static CancelFundingResult.Outcome cancelOutcome(Funding funding) {
        return switch (funding.status()) {
            case CANCELLED -> CancelFundingResult.Outcome.CANCELLED;
            case COMPLETED -> CancelFundingResult.Outcome.COMPLETED;
            case DECLINED -> CancelFundingResult.Outcome.DECLINED;
            case PENDING ->
                    throw new IllegalStateException(
                            "Funding " + funding.id() + " is still Pending");
        };
    }

    private static String declineCode(Funding declined) {
        return declined.requireDeclineReason().code();
    }

    /**
     * The workflow cancels only after Stripe confirmed no charge, and never opens or funds a top-up
     * after that, so meeting a Cancelled Funding there is a broken invariant: fail loudly, never a
     * quiet answer.
     */
    private static ApplicationFailure cancelledFailure(Funding cancelled) {
        return NonRetryable.failure(
                "Funding " + cancelled.id() + " was cancelled",
                WalletActivityFailures.FUNDING_CANCELLED);
    }
}
