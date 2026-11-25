package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentStatus;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.Refund;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.RefundStatus;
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
 * A Top-up as a saga, orchestrated here (S-16.5, S-19, S-20, S-21, S-21.13). Each step that changes
 * another system registers how to undo it, and a failure that means "this Top-up can't happen" runs
 * those compensations in reverse:
 *
 * <table>
 *   <caption>The steps</caption>
 *   <tr><th>Step</th><th>Compensation</th><th>Fails how</th></tr>
 *   <tr><td>Open Funding (wallet-service reserves headroom)</td><td>{@link FundingRelease}</td>
 *       <td>declined: REFUSED, nothing to undo</td></tr>
 *   <tr><td>Create the PaymentIntent</td><td>none: no money moved</td>
 *       <td>Stripe refuses: compensate, FAILED</td></tr>
 *   <tr><td>The Customer pays ({@link PaymentSettlement})</td><td>{@link RefundAttention}
 *       around {@link RefundCompensation}</td><td>cancelled: compensate, CANCELLED</td></tr>
 *   <tr><td>FundWallet, the pivot</td><td>none: last step</td>
 *       <td>declined: compensate (refund, then release), then watch the refund</td></tr>
 * </table>
 *
 * <p>Only a business "no" compensates. An outage is retried until it passes (ADR-0013), so {@code
 * saga.compensate()} is called on named outcomes only, never from a catch-all.
 *
 * <p>A compensation that breaks never closes the workflow on a half-undone Top-up (S-21.14): the
 * refund holds REFUND_NEEDS_ATTENTION until an operator retries it or settles it by hand ({@link
 * #retryRefund}, {@link #settleRefundManually}), and the release calls again, with alerts, until
 * wallet-service answers.
 *
 * <p>Deterministic, as every workflow must be: no clock, no random ids, no I/O here. Everything
 * that touches the world is an activity, and its result is recorded in the workflow's history, so a
 * replay after a crash takes the same path without calling anything twice. The timers are
 * Temporal's: durable, held by the server, and cost nothing while they wait.
 *
 * <p>The refund came with #53, behind {@link Workflow#getVersion}: a history recorded before it
 * that reached the decline replays the old way, failing loudly (S-21.11).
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

    /** Why an operator's Update was rejected: the refund isn't held (S-21.14). */
    static final String NOT_HOLDING = "The refund isn't waiting for an operator";

    /** The {@link Workflow#getVersion} change id for the refund on a declined Funding (S-21.11). */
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
     * until it is answered (S-21.14). A throw left is a bug in our own workflow code: it fails the
     * workflow task, and a deploy resumes it.
     */
    private final Saga saga = new Saga(new Saga.Options.Builder().build());

    private @Nullable StartOutcome start;

    /** Known once FundWallet declines; the refund carries it to the Top-up (S-21.2). */
    private @Nullable String walletDeclineReason;

    @Override
    public void run(Input input) {
        UUID id = input.topUpId();

        OpenFundingResult opened =
                wallet.openFunding(
                        new OpenFundingRequest(
                                id, input.customerId(), input.amount(), input.currency()));
        if (opened.outcome() == OpenFundingResult.Outcome.DECLINED) {
            String reason = Objects.requireNonNull(opened.declineCode(), "declineCode");
            topUps.refuse(id, reason);
            end(StartOutcome.refused(reason));
            return;
        }
        saga.addCompensation(fundingRelease::release, id);

        PaymentIntent intent = createPaymentIntent(input);
        if (intent == null) {
            saga.compensate();
            topUps.fail(id);
            end(StartOutcome.failure());
            return;
        }
        topUps.awaitPayment(id, intent.id());
        payment.open(intent);
        start = StartOutcome.awaitingPayment(intent.clientSecret());

        if (payment.settle(id, input.paymentWindowOrDefault()) == PaymentStatus.CANCELED) {
            saga.compensate();
            topUps.cancel(id);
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

        FundWalletResult funded = wallet.fundWallet(new FundWalletRequest(id));
        if (funded.outcome() != FundWalletResult.Outcome.DECLINED) {
            topUps.funded(id);
            end();
            return;
        }
        walletDeclineReason = Objects.requireNonNull(funded.declineCode(), "declineCode");
        if (isFromBeforeTheRefund()) {
            failWithoutRefund(id, walletDeclineReason);
        }
        saga.compensate();
        refund.watchForLateFailure(id);
        end();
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
        refundAttention.decide(RefundAttention.Choice.RETRY);
    }

    @Override
    public void validateRetryRefund() {
        requireHeldRefund();
    }

    @Override
    public void settleRefundManually() {
        refundAttention.decide(RefundAttention.Choice.SETTLE_MANUALLY);
    }

    @Override
    public void validateSettleRefundManually() {
        requireHeldRefund();
    }

    @Override
    public @Nullable String clientSecret() {
        return payment.clientSecret();
    }

    /** The PaymentIntent, or null if Stripe refused our request outright (S-20.5). */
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

    /** An operator's decision is only taken for a held refund; the Update is rejected otherwise. */
    private void requireHeldRefund() {
        if (!refundAttention.isAwaitingOps()) {
            throw new IllegalStateException(NOT_HOLDING);
        }
    }

    /** A history recorded before #53 that reached a declined Funding (S-21.11). */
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

    private void end(StartOutcome outcome) {
        start = outcome;
        end();
    }

    /** Lets an Update still in flight (a repeated request's) answer before the workflow closes. */
    private void end() {
        Workflow.await(Workflow::isEveryHandlerFinished);
    }
}
