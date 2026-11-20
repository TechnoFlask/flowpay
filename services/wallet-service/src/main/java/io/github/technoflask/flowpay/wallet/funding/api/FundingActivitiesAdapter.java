package io.github.technoflask.flowpay.wallet.funding.api;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivityFailures;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.usecase.CancelFunding;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundWallet;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundingMismatchException;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundingNotFoundException;
import io.github.technoflask.flowpay.wallet.funding.usecase.OpenFunding;
import io.github.technoflask.flowpay.wallet.wallet.usecase.exception.WalletNotProvisionedException;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.ActivityImpl;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * wallet-service's side of {@link WalletActivities}: maps each request to its use case and the
 * answer back (S-17.5). Idempotency on the top-up id lives in the use cases, so a retried activity
 * gets the first run's answer.
 *
 * <p>Three kinds of answer (S-18.5):
 *
 * <ul>
 *   <li>a business outcome (opened, completed, declined, cancelled) is a result value;
 *   <li>a broken invariant (an unknown top-up id, a retry with different input, a request that
 *       can't describe a Funding, a FundWallet after the Funding was cancelled) is a non-retryable
 *       {@link ApplicationFailure}, typed from {@link WalletActivityFailures}, since retrying would
 *       only fail again;
 *   <li>anything else (the database unreachable, a lock timeout) propagates, and Temporal retries
 *       it.
 * </ul>
 */
@Component
@ActivityImpl(taskQueues = WalletActivities.TASK_QUEUE)
@RequiredArgsConstructor
@Slf4j
public class FundingActivitiesAdapter implements WalletActivities {

    /** I-20.8: a Customer with no Wallet is declined, so the card is never charged. */
    static final String WALLET_NOT_PROVISIONED = "WALLET_NOT_PROVISIONED";

    private final OpenFunding openFunding;
    private final FundWallet fundWallet;
    private final CancelFunding cancelFunding;

    @Override
    public OpenFundingResult openFunding(OpenFundingRequest request) {
        try {
            OpenFunding.Result result =
                    openFunding.open(request.topUpId(), request.customerId(), amountOf(request));
            return switch (result) {
                case OpenFunding.Opened _ -> OpenFundingResult.opened();
                case OpenFunding.Declined declined ->
                        OpenFundingResult.declined(declineCode(declined.funding()));
            };
        } catch (WalletNotProvisionedException e) {
            return OpenFundingResult.declined(WALLET_NOT_PROVISIONED);
        } catch (FundingMismatchException e) {
            throw failure(e, WalletActivityFailures.FUNDING_MISMATCH);
        } catch (IllegalArgumentException e) {
            throw failure(e, WalletActivityFailures.INVALID_FUNDING_REQUEST);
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
                // The workflow cancels only after Stripe confirmed no charge (S-18.10), so funding
                // afterwards is a broken invariant: fail loudly, not a quiet decline.
                case FundWallet.Cancelled cancelled ->
                        throw failure(
                                "Funding " + cancelled.funding().id() + " was cancelled",
                                WalletActivityFailures.FUNDING_CANCELLED);
            };
        } catch (FundingNotFoundException e) {
            throw failure(e, WalletActivityFailures.FUNDING_NOT_FOUND);
        }
    }

    @Override
    public CancelFundingResult cancelFunding(CancelFundingRequest request) {
        try {
            Funding funding = cancelFunding.cancel(request.topUpId());
            return new CancelFundingResult(
                    switch (funding.status()) {
                        case CANCELLED -> CancelFundingResult.Outcome.CANCELLED;
                        case COMPLETED -> CancelFundingResult.Outcome.COMPLETED;
                        case DECLINED -> CancelFundingResult.Outcome.DECLINED;
                        case PENDING ->
                                throw new IllegalStateException(
                                        "Funding " + funding.id() + " is still Pending");
                    });
        } catch (FundingNotFoundException e) {
            throw failure(e, WalletActivityFailures.FUNDING_NOT_FOUND);
        }
    }

    /**
     * @throws IllegalArgumentException if the currency is unknown or the amount doesn't parse
     */
    private static Money amountOf(OpenFundingRequest request) {
        return Money.parse(request.amount(), Currency.valueOf(request.currency()));
    }

    private static String declineCode(Funding declined) {
        return declined.requireDeclineReason().name();
    }

    private static ApplicationFailure failure(RuntimeException cause, String type) {
        log.warn("Wallet activity failed, not retryable ({}): {}", type, cause.getMessage());
        return ApplicationFailure.newNonRetryableFailureWithCause(cause.getMessage(), type, cause);
    }

    private static ApplicationFailure failure(String message, String type) {
        log.warn("Wallet activity failed, not retryable ({}): {}", type, message);
        return ApplicationFailure.newNonRetryableFailure(message, type);
    }
}
