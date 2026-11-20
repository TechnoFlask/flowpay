package io.github.technoflask.flowpay.payment.topup.workflow;

import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.FundWalletResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingRequest;
import io.github.technoflask.flowpay.contracts.activities.wallet.OpenFundingResult;
import io.github.technoflask.flowpay.contracts.activities.wallet.WalletActivities;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentGateway.PaymentIntent;
import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Workflow;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * The happy path of a Top-up (S-16.5, S-19): Open Funding → refused, or create the PaymentIntent →
 * awaiting payment → the {@code paymentSucceeded} signal → paid → FundWallet → funded.
 *
 * <p>Deterministic, as every workflow must be: no clock, no random ids, no I/O here. Everything
 * that touches the world is an activity, and its result is recorded in the workflow's history, so a
 * replay after a crash takes the same path without calling anything twice.
 *
 * <p>Not yet here: the payment timeout (#52; until then a Top-up nobody pays waits forever, which
 * no shipped build will do, since M3 merges whole) and the refund when FundWallet declines after
 * the card was charged (#53; until then the workflow fails loudly).
 */
@WorkflowImpl(taskQueues = TopUpWorkflow.TASK_QUEUE)
public class TopUpWorkflowImpl implements TopUpWorkflow {

    /** Not Lombok's @Slf4j: this logger stays quiet while the workflow replays. */
    private static final Logger log = Workflow.getLogger(TopUpWorkflowImpl.class);

    /** The workflow fails with this when the card was charged but the Wallet refused the money. */
    static final String FUNDING_DECLINED_AFTER_PAYMENT = "FundingDeclinedAfterPayment";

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
    private boolean paid;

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

        PaymentIntent intent = payments.createPaymentIntent(id, input.amount(), input.currency());
        topUps.awaitPayment(id, intent.id());
        paymentIntentId = intent.id();
        clientSecret = intent.clientSecret();
        start = StartOutcome.awaitingPayment(intent.clientSecret());

        Workflow.await(() -> paid);
        topUps.paid(id);

        FundWalletResult funded = wallet.fundWallet(new FundWalletRequest(id));
        if (funded.outcome() == FundWalletResult.Outcome.DECLINED) {
            // #53 replaces this with the refund. Until then: loud, never a quiet success.
            log.error(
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
        finish();
    }

    @Override
    public StartOutcome awaitStart() {
        Workflow.await(() -> start != null);
        return Objects.requireNonNull(start);
    }

    @Override
    public void paymentSucceeded(PaymentSucceeded event) {
        if (!event.paymentIntentId().equals(paymentIntentId)) {
            log.warn(
                    "Ignored a payment for {}: this Top-up's PaymentIntent is {}",
                    event.paymentIntentId(),
                    paymentIntentId);
            return;
        }
        paid = true;
    }

    @Override
    public @Nullable String clientSecret() {
        return paid ? null : clientSecret;
    }

    /** Lets an Update still in flight (a repeated request's) answer before the workflow closes. */
    private void finish() {
        Workflow.await(Workflow::isEveryHandlerFinished);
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
