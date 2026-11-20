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
import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Workflow;
import java.time.Duration;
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
 * </ol>
 *
 * <p>Deterministic, as every workflow must be: no clock, no random ids, no I/O here. Everything
 * that touches the world is an activity, and its result is recorded in the workflow's history, so a
 * replay after a crash takes the same path without calling anything twice. The timers are
 * Temporal's: durable, held by the server, and cost nothing while they wait.
 *
 * <p>Not yet here: the refund when FundWallet declines after the card was charged (#53; until then
 * the workflow fails loudly).
 */
@WorkflowImpl(taskQueues = TopUpWorkflow.TASK_QUEUE)
public class TopUpWorkflowImpl implements TopUpWorkflow {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(TopUpWorkflowImpl.class);

    /** The workflow fails with this when the card was charged but the Wallet refused the money. */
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

    /** Checks before a human is told; the workflow keeps checking after (S-20.4). */
    static final int STATUS_CHECKS_BEFORE_ALERT = 10;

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
        fund(id);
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

    private void fund(UUID id) {
        FundWalletResult funded = wallet.fundWallet(new FundWalletRequest(id));
        if (funded.outcome() == FundWalletResult.Outcome.DECLINED) {
            // #53 replaces this with the refund. Until then: loud, never a quiet success.
            log.error(
                    Alerts.ALERT,
                    "Top-up {} was paid but its Funding was declined ({}); refund it by hand",
                    id,
                    funded.declineCode());
            throw ApplicationFailure.newNonRetryableFailure(
                    "Top-up "
                            + id
                            + " was paid but its Funding was declined: "
                            + funded.declineCode(),
                    FUNDING_DECLINED_AFTER_PAYMENT);
        }
        topUps.funded(id);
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
