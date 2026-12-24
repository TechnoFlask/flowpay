package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.payment.shared.workflow.ActivityFailures;
import io.github.technoflask.flowpay.payment.topup.domain.ManualSettlement;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentStatus;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.RefundStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga.HeldRefundDecision;
import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Saga;
import io.temporal.workflow.Workflow;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * A Top-up as a saga, orchestrated here. Each step that changes another system registers how to
 * undo it, and a failure that means "this Top-up can't happen" runs those compensations in reverse:
 *
 * <table>
 *   <caption>The steps</caption>
 *   <tr><th>Step</th><th>Compensation</th><th>Fails how</th></tr>
 *   <tr><td>Open Funding (wallet-service reserves headroom)</td><td>{@link FundingRelease}</td>
 *       <td>declined: REFUSED, nothing to undo</td></tr>
 *   <tr><td>Create the PaymentIntent</td><td>none: no money moved</td>
 *       <td>Stripe refuses: FAILED, compensate</td></tr>
 *   <tr><td>The Customer pays ({@link PaymentSettlement})</td><td>{@link RefundAttention}
 *       around {@link RefundCompensation}</td><td>cancelled: CANCELLED, compensate</td></tr>
 *   <tr><td>FundWallet</td><td>none: last step</td>
 *       <td>declined, or broke: compensate (refund, then release)</td></tr>
 * </table>
 *
 * <p>FAILED and CANCELLED are written before the release: they describe the payment, and are true
 * the moment Stripe answers. A release that is stuck then leaves only headroom reserved, not a
 * Top-up that looks payable.
 *
 * <p>An outage never compensates. It is retried until it passes (ADR-0013), so a step that fails
 * here has said no, or is broken: a bug or a broken invariant that retrying would only repeat. What
 * a broken step does depends on what it leaves behind:
 *
 * <ul>
 *   <li>FundWallet: the card is charged, so refund at once rather than hold a Customer's money;
 *   <li>asking Stripe about the payment: the Customer may still pay, so {@link PaymentSettlement}
 *       stays open and asks again;
 *   <li>the refund: {@link RefundAttention} holds it for an operator ({@link #retryRefund}, {@link
 *       #settleRefundManually});
 *   <li>the release: {@link FundingRelease} calls again until wallet-service answers;
 *   <li>any other (one of our own moves of the row, mostly): alert at once, and fail. Once the
 *       cause is fixed, an operator's {@code recover} resumes the workflow at that step.
 * </ul>
 *
 * <p>Only an {@link ActivityFailure} is caught, never a plain exception: that one is a bug in the
 * workflow's own code, it fails the workflow task, and a deploy resumes it.
 *
 * <p>Deterministic, as every workflow must be: no clock, no random ids, no I/O here. Everything
 * that touches the world is an activity, and its result is recorded in the workflow's history, so a
 * replay after a crash takes the same path without calling anything twice. The timers are
 * Temporal's: durable, held by the server, and cost nothing while they wait.
 *
 * <p>The refund came with #53, behind {@link Workflow#getVersion}: a history recorded before it
 * that reached the decline replays the old way, failing loudly.
 */
@WorkflowImpl(taskQueues = TopUpWorkflow.TASK_QUEUE)
public class TopUpWorkflowImpl implements TopUpWorkflow {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(TopUpWorkflowImpl.class);

    /**
     * Before #53, the workflow failed with this when the card was charged but the Wallet refused
     * the money. Kept for those histories' replay.
     */
    static final String FUNDING_DECLINED_AFTER_PAYMENT = "FundingDeclinedAfterPayment";

    /** The refund's reason when FundWallet broke: ours, since wallet-service gave none. */
    static final String FUNDING_FAILED = "PAYMENT_FUNDING_FAILED";

    /** Why an operator's Update was rejected: the refund isn't held. */
    static final String NOT_HOLDING = "The refund isn't waiting for an operator";

    /** The {@link Workflow#getVersion} change id for the refund on a declined Funding. */
    static final String REFUND_ON_DECLINE = "refund-on-decline";

    private final WalletActivities wallet =
            ActivityStubs.of(WalletActivities.class, WalletActivities.TASK_QUEUE);
    private final PaymentActivities payments =
            ActivityStubs.of(PaymentActivities.class, TASK_QUEUE);
    private final TopUpActivities topUps = ActivityStubs.of(TopUpActivities.class, TASK_QUEUE);

    private final PaymentSettlement payment = new PaymentSettlement(payments);
    private final RefundNews refundNews = new RefundNews();
    private final FundingRelease fundingRelease = new FundingRelease(wallet);
    private final RefundCompensation refund = new RefundCompensation(payments, topUps, refundNews);
    private final RefundAttention refundAttention = new RefundAttention(refund, topUps);

    /**
     * Sequential, in reverse order of registration, and stopping at the first compensation that
     * throws. Neither is meant to: the refund holds for an operator, and the release calls again
     * until it is answered. A throw left is a bug in our own workflow code: it fails the workflow
     * task, and a deploy resumes it.
     */
    private final Saga saga = new Saga(new Saga.Options.Builder().build());

    private @Nullable StartOutcome start;

    /** Known once FundWallet declines or breaks; the refund carries it to the Top-up. */
    private @Nullable String walletDeclineReason;

    @Override
    public void run(Input input) {
        try {
            topUp(input);
        } catch (ActivityFailure e) {
            log.error(
                    Alerts.ALERT,
                    "Top-up {}: its workflow stopped at a step that broke ({}); the card may be"
                            + " charged. Fix the cause (for a state conflict, put the row right),"
                            + " then POST /v1/ops/top-ups/{}/recover to resume it at that step",
                    input.topUpId(),
                    ActivityFailures.describe(e),
                    input.topUpId());
            throw e;
        }
    }

    private void topUp(Input input) {
        UUID id = input.topUpId();

        OpenFundingResult opened =
                wallet.openFunding(
                        new OpenFundingRequest(
                                id, input.customerId(), input.amount(), input.currency()));
        if (opened.outcome() == OpenFundingResult.Outcome.DECLINED) {
            String reason = Objects.requireNonNull(opened.declineCode(), "declineCode");
            topUps.refuse(id, reason);
            start = StartOutcome.refused(reason);
            end();
            return;
        }
        saga.addCompensation(fundingRelease::release, id);

        PaymentIntent intent = createPaymentIntent(input);
        if (intent == null) {
            topUps.fail(id);
            // Before the release, which may take long: the Customer's request is waiting for this.
            start = StartOutcome.failure();
            saga.compensate();
            end();
            return;
        }
        topUps.awaitPayment(id, intent.id());
        payment.open(intent);
        start = StartOutcome.awaitingPayment(intent.clientSecret());

        if (payment.settle(id, input.paymentWindowOrDefault()) == PaymentStatus.CANCELED) {
            topUps.cancel(id);
            saga.compensate();
            end();
            return;
        }
        topUps.paid(id);
        saga.addCompensation(
                () ->
                        refundAttention.compensate(
                                id,
                                intent.id(),
                                Objects.requireNonNull(
                                        walletDeclineReason, "walletDeclineReason")));

        String notFunded = fundWallet(id);
        if (notFunded == null) {
            topUps.funded(id);
            end();
            return;
        }
        walletDeclineReason = notFunded;
        saga.compensate();
        end();
        refund.recordFailureAlreadyHeard(id);
    }

    @Override
    public StartOutcome awaitStart() {
        Workflow.await(() -> start != null);
        return Objects.requireNonNull(start);
    }

    @Override
    public void paymentSucceeded(PaymentSucceeded event) {
        payment.succeeded(event.paymentIntentId());
    }

    @Override
    public void paymentCanceled(PaymentCanceled event) {
        payment.canceled(event.paymentIntentId());
    }

    @Override
    public void refundSucceeded(RefundSucceeded event) {
        refundNews.hear(new Refund(event.refundId(), RefundStatus.SUCCEEDED, null));
    }

    @Override
    public void refundFailed(RefundFailed event) {
        refundNews.hear(new Refund(event.refundId(), RefundStatus.FAILED, event.failureReason()));
    }

    @Override
    public void refundCanceled(RefundCanceled event) {
        refundNews.hear(new Refund(event.refundId(), RefundStatus.CANCELED, null));
    }

    @Override
    public void retryRefund() {
        refundAttention.decide(new HeldRefundDecision.Retry());
    }

    @Override
    public void validateRetryRefund() {
        requireHeldRefund();
    }

    @Override
    public void settleRefundManually(ManualSettlement settlement) {
        refundAttention.decide(new HeldRefundDecision.SettleManually(settlement));
    }

    @Override
    public void validateSettleRefundManually(ManualSettlement settlement) {
        requireHeldRefund();
    }

    @Override
    public @Nullable String clientSecret() {
        return payment.clientSecret();
    }

    /** The PaymentIntent, or null if Stripe refused our request outright. */
    private @Nullable PaymentIntent createPaymentIntent(Input input) {
        try {
            return payments.createPaymentIntent(input.topUpId(), input.amount(), input.currency());
        } catch (ActivityFailure e) {
            // Retries are unlimited, so only a non-retryable failure gets here; check its type
            // anyway, so a different failure is never mistaken for Stripe's refusal.
            if (e.getCause() instanceof ApplicationFailure failure
                    && PaymentActivitiesImpl.PAYMENT_GATEWAY_REJECTED.equals(failure.getType())) {
                log.error(
                        Alerts.ALERT,
                        "Top-up {}: Stripe refused to create its PaymentIntent ({}); the Top-up"
                                + " FAILED. A bug or misconfiguration on our side",
                        input.topUpId(),
                        failure.getOriginalMessage());
                return null;
            }
            throw e;
        }
    }

    /**
     * Funds the Wallet with the charged money.
     *
     * @return null once funded; else why not, for the refund: wallet-service's decline code, or
     *     {@link #FUNDING_FAILED} if the step broke
     */
    private @Nullable String fundWallet(UUID id) {
        FundWalletResult funded;
        try {
            funded = wallet.fundWallet(new FundWalletRequest(id));
        } catch (ActivityFailure e) {
            log.error(
                    Alerts.ALERT,
                    "Top-up {}: funding its Wallet broke after the card was charged ({}); refunding"
                            + " the Customer now. Fix the cause before it repeats",
                    id,
                    ActivityFailures.describe(e));
            return FUNDING_FAILED;
        }
        if (funded.outcome() != FundWalletResult.Outcome.DECLINED) {
            return null;
        }
        String reason = Objects.requireNonNull(funded.declineCode(), "declineCode");
        if (isFromBeforeTheRefund()) {
            failWithoutRefund(id, reason);
        }
        return reason;
    }

    /** An operator's decision is only taken for a held refund; the Update is rejected otherwise. */
    private void requireHeldRefund() {
        if (!refundAttention.isAwaitingOps()) {
            throw new IllegalStateException(NOT_HOLDING);
        }
    }

    /** A history recorded before #53 that reached a declined Funding. */
    private static boolean isFromBeforeTheRefund() {
        return Workflow.getVersion(REFUND_ON_DECLINE, Workflow.DEFAULT_VERSION, 1)
                == Workflow.DEFAULT_VERSION;
    }

    /** How such a history ran: alert and fail, with no compensation. Replayed as it was. */
    private static void failWithoutRefund(UUID id, String reason) {
        log.error(
                Alerts.ALERT,
                "Top-up {} was paid but its Funding was declined ({}); refund it by hand",
                id,
                reason);
        throw ApplicationFailure.newNonRetryableFailure(
                "Top-up " + id + " was paid but its Funding was declined: " + reason,
                FUNDING_DECLINED_AFTER_PAYMENT);
    }

    /** Lets an Update still in flight (a repeated request's) answer before the workflow closes. */
    private void end() {
        Workflow.await(Workflow::isEveryHandlerFinished);
    }
}
