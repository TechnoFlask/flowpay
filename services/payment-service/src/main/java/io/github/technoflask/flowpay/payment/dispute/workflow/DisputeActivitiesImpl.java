package io.github.technoflask.flowpay.payment.dispute.workflow;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeNews;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeProvider;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeProvider.Reported;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.dispute.usecase.AdvanceDispute;
import io.github.technoflask.flowpay.payment.dispute.usecase.DisputeConflictException;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeWorkflow.News;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.temporal.failure.ApplicationFailure;
import io.temporal.spring.boot.ActivityImpl;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Maps each activity to {@link AdvanceDispute} or the {@link DisputeProvider}. A conflict on the
 * record and a request the provider refuses fail non-retryable; anything else (the database or
 * Stripe down) propagates, and Temporal retries it.
 */
@Component
@ActivityImpl(taskQueues = DisputeWorkflow.TASK_QUEUE)
@RequiredArgsConstructor
@Slf4j
public class DisputeActivitiesImpl implements DisputeActivities {

    static final String DISPUTE_CONFLICT = "DisputeConflict";
    static final String DISPUTE_FETCH_REJECTED = "DisputeFetchRejected";

    private final AdvanceDispute advance;
    private final DisputeProvider provider;

    @Override
    public Stored record(News news) {
        AdvanceDispute.Recorded recorded =
                guarded(
                        () ->
                                advance.record(
                                        new DisputeNews(
                                                news.disputeId(),
                                                news.paymentIntentId(),
                                                news.topUpId(),
                                                Money.parse(
                                                        news.amount(),
                                                        Currency.valueOf(news.currency())),
                                                news.reason(),
                                                news.evidenceDueBy(),
                                                news.status(),
                                                news.openedAt())));
        return stored(recorded.dispute(), recorded.isNew());
    }

    @Override
    public TopUpView topUp(UUID topUpId) {
        TopUp topUp = guarded(() -> advance.topUp(topUpId));
        return new TopUpView(topUp.state(), topUp.amount().toPlainString());
    }

    @Override
    public Stored held(String disputeId, String heldAmount, String currency) {
        Money held = Money.parse(heldAmount, Currency.valueOf(currency));
        return stored(guarded(() -> advance.held(disputeId, held)), false);
    }

    @Override
    public Stored move(String disputeId, DisputeStatus target) {
        return stored(guarded(() -> advance.move(disputeId, target)), false);
    }

    @Override
    public Reported fetch(String disputeId) {
        try {
            return provider.fetch(disputeId);
        } catch (DisputeProvider.RejectedException e) {
            throw failure(e, DISPUTE_FETCH_REJECTED);
        }
    }

    private static Stored stored(Dispute dispute, boolean isNew) {
        Money shortfall = dispute.shortfall();
        return new Stored(
                dispute.status(), shortfall == null ? null : shortfall.toPlainString(), isNew);
    }

    private static <T> T guarded(Supplier<T> call) {
        try {
            return call.get();
        } catch (DisputeConflictException e) {
            throw failure(e, DISPUTE_CONFLICT);
        }
    }

    private static ApplicationFailure failure(RuntimeException cause, String type) {
        log.warn("Dispute activity failed, not retryable ({}): {}", type, cause.getMessage());
        return ApplicationFailure.newNonRetryableFailureWithCause(cause.getMessage(), type, cause);
    }
}
