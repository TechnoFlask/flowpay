package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.CancelFundingResult;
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
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * A Top-up from start to end (S-16.5, S-19, S-20):
 *
 * <ol>
 *   <li>Open Funding → refused, and done.
 *   <li>Create the PaymentIntent → if Stripe refuses our request: release the Funding, FAILED.
 *   <li>Awaiting payment, for at most {@link #PAYMENT_WINDOW}. A {@code paymentSucceeded} signal
 *       ends the wait as paid; a {@code paymentCanceled} signal as cancelled; the timer by asking
 *       Stripe to cancel, and Stripe's answer decides (S-18.10).
 *   <li>While Stripe says {@code processing}, ask again with backoff (S-20.4).
 *   <li>Succeeded → paid → FundWallet → funded. Cancelled → release the Funding → cancelled.
 *   <li>FundWallet declined after the charge → refunding → refund in full → wait for its outcome:
 *       refunded (then watched 30 days for a late failure), refund failed, or disputed (S-21).
 * </ol>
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

    /**
     * How long a Customer has to pay (S-16.9). A constant (S-20.3): a running workflow keeps the
     * timer it started with, so changing this affects only workflows started after the deploy.
     */
    static final Duration PAYMENT_WINDOW = Duration.ofMinutes(5);

    /**
     * While Stripe says processing: first check after a minute, doubling, at most an hour apart.
     */
    static final Duration FIRST_STATUS_CHECK = Duration.ofMinutes(1);

    static final Duration MAX_STATUS_CHECK_INTERVAL = Duration.ofHours(1);

    /** Checks before a human is told; the workflow keeps checking after (S-20.4, S-21.7). */
    static final int STATUS_CHECKS_BEFORE_ALERT = 10;

    /**
     * How long a succeeded refund is watched: Stripe says a card refund can fail up to 30 days
     * later, counted from the later of its two starting points, the success (S-21.6).
     */
    static final Duration LATE_FAILURE_WINDOW = Duration.ofDays(30);

    /** The {@link Workflow#getVersion} change id for the refund on a declined Funding (S-21.11). */
    static final String REFUND_ON_DECLINE = "refund-on-decline";

    /**
     * Transient failures retry with backoff for as long as it takes (S-18.10): 1 s, doubling, at
     * most a minute apart. A broken invariant comes back non-retryable and stops at once.
     */
    private static final RetryOptions RETRY =
            RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(1))
                    .setBackoffCoefficient(2)
                    .setMaximumInterval(Duration.ofMinutes(1))
                    .build();

    private final WalletActivities wallet =
            activities(WalletActivities.class, WalletActivities.TASK_QUEUE);
    private final PaymentActivities payments = activities(PaymentActivities.class, TASK_QUEUE);
    private final TopUpActivities topUps = activities(TopUpActivities.class, TASK_QUEUE);

    private @Nullable StartOutcome start;
    private @Nullable String paymentIntentId;
    private @Nullable String clientSecret;

    /** Set by the signals: Stripe's news, which ends any wait. */
    private boolean paid;

    private boolean canceled;

    /** True from the PaymentIntent until the wait for payment ends. */
    private boolean payable;

    /** Stripe's latest news per refund, by {@code re_} id; see {@link #hear}. */
    private final Map<String, Refund> refundNews = new HashMap<>();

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
            start = StartOutcome.refused(reason);
            finish();
            return;
        }

        PaymentIntent intent = createPaymentIntent(input);
        if (intent == null) {
            fail(id);
            return;
        }
        topUps.awaitPayment(id, intent.id());
        paymentIntentId = intent.id();
        clientSecret = intent.clientSecret();
        payable = true;
        start = StartOutcome.awaitingPayment(intent.clientSecret());

        Workflow.await(PAYMENT_WINDOW, () -> paid || canceled);
        PaymentStatus outcome = settle(id, intent.id());
        payable = false;

        if (outcome == PaymentStatus.CANCELED) {
            releaseFunding(id);
            topUps.cancel(id);
            finish();
            return;
        }
        topUps.paid(id);
        fund(id, intent.id());
        finish();
    }

    @Override
    public StartOutcome awaitStart() {
        Workflow.await(() -> start != null);
        return Objects.requireNonNull(start);
    }

    @Override
    public void paymentSucceeded(PaymentSucceeded event) {
        if (isOurs(event.paymentIntentId(), "payment")) {
            paid = true;
        }
    }

    @Override
    public void paymentCanceled(PaymentCanceled event) {
        if (isOurs(event.paymentIntentId(), "cancellation")) {
            canceled = true;
        }
    }

    @Override
    public void refundSucceeded(RefundSucceeded event) {
        hear(new Refund(event.refundId(), RefundStatus.SUCCEEDED, null));
    }

    @Override
    public void refundFailed(RefundFailed event) {
        hear(new Refund(event.refundId(), RefundStatus.FAILED, event.failureReason()));
    }

    @Override
    public void refundCanceled(RefundCanceled event) {
        hear(new Refund(event.refundId(), RefundStatus.CANCELED, null));
    }

    @Override
    public @Nullable String clientSecret() {
        return payable && !paid && !canceled ? clientSecret : null;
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

    /** Compensate Open Funding's reservation, then end FAILED (S-20.5). */
    private void fail(UUID id) {
        releaseFunding(id);
        topUps.fail(id);
        start = StartOutcome.failure();
        finish();
    }

    /**
     * Where the payment ended up: SUCCEEDED or CANCELED, never anything else (S-18.10, S-20.4,
     * S-20.7). A signal is Stripe's own news, so it needs no call; otherwise the timer fired, and
     * we ask Stripe to cancel. While Stripe says processing, ask again with backoff, for as long as
     * it takes: money in flight can't be cancelled.
     */
    private PaymentStatus settle(UUID id, String pi) {
        PaymentStatus status = signalled();
        if (status == null) {
            status = payments.cancelPaymentIntent(pi);
        }
        Duration wait = FIRST_STATUS_CHECK;
        int checks = 0;
        while (status == PaymentStatus.PROCESSING || status == PaymentStatus.AWAITING_CUSTOMER) {
            if (status == PaymentStatus.AWAITING_CUSTOMER) {
                // The processing payment failed and the PaymentIntent is open again: the cancel
                // path, whose answer is final unless the Customer is paying right now.
                status = payments.cancelPaymentIntent(pi);
                if (status == PaymentStatus.AWAITING_CUSTOMER) {
                    throw ApplicationFailure.newNonRetryableFailure(
                            "Stripe accepted no cancel for " + pi + " but says it is unpaid",
                            "UnexpectedPaymentStatus");
                }
                continue;
            }
            Workflow.await(wait, () -> paid || canceled);
            checks++;
            PaymentStatus news = signalled();
            status = news != null ? news : payments.paymentStatus(pi);
            if (status == PaymentStatus.PROCESSING && checks == STATUS_CHECKS_BEFORE_ALERT) {
                log.error(
                        Alerts.ALERT,
                        "Top-up {}: PaymentIntent {} still processing after {} checks; still"
                                + " checking hourly. Look it up in Stripe",
                        id,
                        pi,
                        checks);
            }
            wait = min(wait.multipliedBy(2), MAX_STATUS_CHECK_INTERVAL);
        }
        return status;
    }

    /** What the signals said, or null if Stripe hasn't told us anything. */
    private @Nullable PaymentStatus signalled() {
        if (paid) {
            return PaymentStatus.SUCCEEDED;
        }
        return canceled ? PaymentStatus.CANCELED : null;
    }

    /**
     * FundWallet, then FUNDED; or, if the Wallet declined after the card was charged, the refund.
     * Only a business Declined gets here: wallet-service being down is retried, never compensated
     * (ADR-0013).
     */
    private void fund(UUID id, String pi) {
        FundWalletResult funded = wallet.fundWallet(new FundWalletRequest(id));
        if (funded.outcome() != FundWalletResult.Outcome.DECLINED) {
            topUps.funded(id);
            return;
        }
        String reason = Objects.requireNonNull(funded.declineCode(), "declineCode");
        if (Workflow.getVersion(REFUND_ON_DECLINE, Workflow.DEFAULT_VERSION, 1)
                == Workflow.DEFAULT_VERSION) {
            // A history from before #53 that reached this branch: replay it as it ran (S-21.11).
            log.error(
                    Alerts.ALERT,
                    "Top-up {} was paid but its Funding was declined ({}); refund it by hand",
                    id,
                    reason);
            throw ApplicationFailure.newNonRetryableFailure(
                    "Top-up " + id + " was paid but its Funding was declined: " + reason,
                    FUNDING_DECLINED_AFTER_PAYMENT);
        }
        refund(id, pi, reason);
    }

    /**
     * The compensation (S-21): REFUNDING, then the refund, then wait for its outcome. A refund that
     * succeeds is watched for another {@link #LATE_FAILURE_WINDOW}, since a card's bank can still
     * return it.
     */
    private void refund(UUID id, String pi, String walletDeclineReason) {
        topUps.refunding(id, walletDeclineReason);
        Refund requested = requestRefund(id, pi);
        if (requested == null) {
            return;
        }
        Refund outcome = awaitRefundOutcome(id, requested);
        if (outcome.status() == RefundStatus.SUCCEEDED) {
            topUps.refunded(id, outcome.id());
            watchForLateFailure(id, outcome.id());
            return;
        }
        topUps.refundFailed(id, outcome.id());
        alertRefundFailed(id, outcome);
    }

    /**
     * The refund Stripe made (or had made already, S-21.4); null when there is none and the Top-up
     * has already ended: DISPUTED (S-21.5) or REFUND_FAILED because Stripe refused our request.
     */
    private @Nullable Refund requestRefund(UUID id, String pi) {
        try {
            return payments.refund(id, pi);
        } catch (ActivityFailure e) {
            if (!(e.getCause() instanceof ApplicationFailure failure)) {
                throw e;
            }
            if (PaymentActivitiesImpl.CHARGE_DISPUTED.equals(failure.getType())) {
                topUps.disputed(id);
                log.error(
                        Alerts.ALERT,
                        "Top-up {}: the charge on {} is disputed, so it was not refunded; the"
                                + " Top-up is DISPUTED. Don't pay the Customer by hand: the dispute"
                                + " is bringing the money back",
                        id,
                        pi);
                return null;
            }
            if (PaymentActivitiesImpl.PAYMENT_GATEWAY_REJECTED.equals(failure.getType())) {
                topUps.refundFailed(id, null);
                log.error(
                        Alerts.ALERT,
                        "Top-up {}: Stripe refused to refund {} ({}); REFUND_FAILED. The"
                                + " Customer's money is in our Stripe balance: pay it back by hand",
                        id,
                        pi,
                        failure.getOriginalMessage());
                return null;
            }
            throw e;
        }
    }

    /**
     * Waits until the refund is no longer pending (S-21.7): Stripe's news ends any wait, and a
     * timer asks Stripe in case a webhook was lost, with #52's backoff and alert.
     */
    private Refund awaitRefundOutcome(UUID id, Refund requested) {
        String re = requested.id();
        Refund latest = later(requested, refundNews.get(re));
        Duration wait = FIRST_STATUS_CHECK;
        int checks = 0;
        while (latest.status() == RefundStatus.PENDING) {
            Workflow.await(wait, () -> isDecided(refundNews.get(re)));
            checks++;
            Refund news = refundNews.get(re);
            latest = isDecided(news) ? Objects.requireNonNull(news) : payments.refundStatus(re);
            if (latest.status() == RefundStatus.PENDING && checks == STATUS_CHECKS_BEFORE_ALERT) {
                log.error(
                        Alerts.ALERT,
                        "Top-up {}: refund {} still pending after {} checks; still checking"
                                + " hourly. A pending card refund usually means our Stripe balance"
                                + " can't cover it",
                        id,
                        re,
                        checks);
            }
            wait = min(wait.multipliedBy(2), MAX_STATUS_CHECK_INTERVAL);
        }
        return latest;
    }

    /**
     * After a success, wait {@link #LATE_FAILURE_WINDOW} for a {@code refund.failed}, then ask
     * Stripe once more in case its webhook was lost. A later failure finds the workflow closed and
     * the webhook records it (S-21.10).
     */
    private void watchForLateFailure(UUID id, String re) {
        boolean told = Workflow.await(LATE_FAILURE_WINDOW, () -> hasFailed(refundNews.get(re)));
        Refund last = told ? Objects.requireNonNull(refundNews.get(re)) : payments.refundStatus(re);
        if (hasFailed(last)) {
            topUps.refundFailedAfterSuccess(id);
            alertRefundFailed(id, last);
        }
    }

    private static void alertRefundFailed(UUID id, Refund refund) {
        log.error(
                Alerts.ALERT,
                "Top-up {}: refund {} ended {} ({}); REFUND_FAILED. The Customer's money is in our"
                        + " Stripe balance: pay it back by hand, then mark it REFUNDED_MANUALLY",
                id,
                refund.id(),
                refund.status(),
                refund.failureReason());
    }

    /** Stripe's news, kept by {@code re_} id: a webhook can arrive before the activity's result. */
    private void hear(Refund news) {
        refundNews.merge(news.id(), news, TopUpWorkflowImpl::later);
    }

    /**
     * The more final of two answers about one refund, since webhooks can arrive out of order: a
     * success can turn into a failure, never the other way.
     */
    private static Refund later(Refund known, @Nullable Refund news) {
        if (news == null) {
            return known;
        }
        return rank(news.status()) > rank(known.status()) ? news : known;
    }

    private static int rank(RefundStatus status) {
        return switch (status) {
            case PENDING -> 0;
            case SUCCEEDED -> 1;
            case FAILED, CANCELED -> 2;
        };
    }

    private static boolean isDecided(@Nullable Refund refund) {
        return refund != null && refund.status() != RefundStatus.PENDING;
    }

    private static boolean hasFailed(@Nullable Refund refund) {
        return refund != null
                && (refund.status() == RefundStatus.FAILED
                        || refund.status() == RefundStatus.CANCELED);
    }

    /**
     * Cancel Funding releases Open Funding's reservation (S-18.9). Only CANCELLED is expected:
     * COMPLETED would mean money in a Wallet with no charge behind it, DECLINED a Funding that
     * already ended. Neither can happen here, so a human is told and nothing is done for them.
     */
    private void releaseFunding(UUID id) {
        CancelFundingResult released = wallet.cancelFunding(new CancelFundingRequest(id));
        if (released.outcome() != CancelFundingResult.Outcome.CANCELLED) {
            log.error(
                    Alerts.ALERT,
                    "Top-up {}: cancelling its Funding found it {}, not PENDING; check the"
                            + " Wallet against Stripe",
                    id,
                    released.outcome());
        }
    }

    private boolean isOurs(String eventPaymentIntentId, String what) {
        if (eventPaymentIntentId.equals(paymentIntentId)) {
            return true;
        }
        log.warn(
                "Ignored a {} for {}: this Top-up's PaymentIntent is {}",
                what,
                eventPaymentIntentId,
                paymentIntentId);
        return false;
    }

    /** Lets an Update still in flight (a repeated request's) answer before the workflow closes. */
    private void finish() {
        Workflow.await(Workflow::isEveryHandlerFinished);
    }

    private static Duration min(Duration a, Duration b) {
        return a.compareTo(b) <= 0 ? a : b;
    }

    private static <T> T activities(Class<T> type, String taskQueue) {
        return Workflow.newActivityStub(
                type,
                ActivityOptions.newBuilder()
                        .setTaskQueue(taskQueue)
                        .setStartToCloseTimeout(Duration.ofSeconds(10))
                        .setRetryOptions(RETRY)
                        .build());
    }
}
