package io.github.technoflask.flowpay.payment.topup.usecase;

import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.Change;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.MisroutedEvent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.OtherEvent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.PaymentChanged;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.PaymentEvent;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.RefundChange;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.RefundChanged;
import io.github.technoflask.flowpay.payment.topup.domain.PaymentEvents.UnreadableEvent;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpSaga;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.PaymentEventLog;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository.Written;
import io.github.technoflask.flowpay.payment.topup.tracing.TopUpTracing;
import io.github.technoflask.flowpay.platform.Alerts;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * What a verified webhook means for its Top-up. The handler stays thin: check the event against our
 * row, pass the news to the workflow, log it. Every outcome here is answered 200; only {@link
 * TopUpSaga.UnavailableException} (Temporal can't be reached) escapes, so Stripe retries.
 *
 * <ol>
 *   <li>A dispute event, which belongs on the dispute endpoint, or one carrying the wrong object →
 *       logged, and a human is alerted.
 *   <li>Neither a payment nor a refund outcome → logged, nothing else.
 *   <li>No Top-up for it → logged; nothing to do.
 *   <li>Doesn't match the Top-up ({@code pi_}, amount or currency) → not signalled; a human is
 *       alerted with the references. Nothing automatic can fix it.
 *   <li>Matches → signal the workflow. If it has closed already, the row must agree with the news:
 *       it is in the state the news leads to, or in one that can follow it ({@link
 *       TopUpState#isAtOrAfter}), since Stripe resends for days and in any order. If the row
 *       contradicts the news, alert.
 * </ol>
 *
 * <p>A refund's outcome finds its Top-up by the payment it refunds, then is signalled the same way.
 * One closed-workflow case writes the row itself: the workflow ends once the refund succeeds, so a
 * {@code refund.failed} for a Top-up that closed REFUNDED becomes REFUND_FAILED here.
 *
 * <p>The log is written after the signal: if writing it fails, Stripe retries, and the repeated
 * signal is a no-op.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class HandlePaymentEvent {

    private final TopUpRepository topUps;
    private final TopUpSaga saga;
    private final PaymentEventLog eventLog;
    private final TopUpTracing tracing;
    private final Clock clock;

    /** What was done with an event; also its {@code outcome} in the event log. */
    public enum Outcome {
        SIGNALLED,
        IGNORED,
        /** A dispute event sent to this endpoint; see {@link MisroutedEvent}. */
        MISROUTED,
        /** The event carries the wrong object for its type; see {@link UnreadableEvent}. */
        UNREADABLE,
        UNKNOWN_TOP_UP,
        MISMATCH,
        /** The workflow had closed; the row agrees with the news. */
        LATE,
        /** The workflow had closed; the row contradicts the news. */
        CONTRADICTS,
        /** The workflow had closed REFUNDED; the refund failed after all, recorded here. */
        REFUND_FAILED_LATE
    }

    /**
     * @throws TopUpSaga.UnavailableException if the workflow engine can't be reached
     */
    public Outcome handle(PaymentEvent event) {
        return switch (event) {
            case MisroutedEvent misrouted -> {
                log.error(
                        Alerts.ALERT,
                        "Stripe event {} ({}, payment {}) reached the top-up endpoint, but it"
                                + " belongs on the dispute endpoint: nothing done. Tick it on the"
                                + " dispute endpoint in Stripe's dashboard, then resend it there",
                        misrouted.eventId(),
                        misrouted.type(),
                        misrouted.paymentIntentId());
                yield logged(event, misrouted.paymentIntentId(), null, Outcome.MISROUTED);
            }
            case UnreadableEvent unreadable -> {
                log.error(
                        Alerts.ALERT,
                        "Stripe event {} ({}) doesn't carry the object its type should: nothing"
                                + " done. Look it up in Stripe. A payment's outcome isn't lost: the"
                                + " Top-up asks Stripe itself when its payment window ends. A"
                                + " refund's may be: compare the Top-up's refund with Stripe's",
                        unreadable.eventId(),
                        unreadable.type());
                yield logged(event, null, null, Outcome.UNREADABLE);
            }
            case OtherEvent other -> {
                log.info("Stripe event {} ({}) has no handler", other.eventId(), other.type());
                yield logged(event, other.paymentIntentId(), null, Outcome.IGNORED);
            }
            case PaymentChanged changed ->
                    logged(event, changed.paymentIntentId(), changed.topUpId(), handle(changed));
            case RefundChanged refund -> {
                @Nullable TopUp topUp =
                        topUps.findByPaymentIntent(refund.paymentIntentId()).orElse(null);
                yield logged(
                        event,
                        refund.paymentIntentId(),
                        topUp == null ? null : topUp.id(),
                        handle(refund, topUp));
            }
        };
    }

    /**
     * @param topUp the Top-up whose payment the refund is for, or null if none of ours has it
     */
    private Outcome handle(RefundChanged event, @Nullable TopUp topUp) {
        if (topUp == null) {
            log.warn(
                    "Stripe event {} for refund {} names a payment {} no Top-up of ours has",
                    event.eventId(),
                    event.refundId(),
                    event.paymentIntentId());
            return Outcome.UNKNOWN_TOP_UP;
        }
        if (saga.tellRefund(topUp.id(), event.change(), event.refundId(), event.failureReason())) {
            return Outcome.SIGNALLED;
        }
        return afterTheWorkflow(topUp, event);
    }

    /**
     * A late refund event: the workflow closed, so the row has the final word, except for a failure
     * after REFUNDED, which only this webhook can still record.
     */
    private Outcome afterTheWorkflow(TopUp topUp, RefundChanged event) {
        TopUp now = topUps.find(topUp.id()).orElse(topUp);
        boolean ours = event.refundId().equals(now.refundId());
        boolean failed = event.change() != RefundChange.SUCCEEDED;
        if (ours && failed && now.state() == TopUpState.REFUNDED && failLate(now)) {
            log.error(
                    Alerts.ALERT,
                    "Top-up {}: refund {} ended {} ({}) after the Top-up closed REFUNDED; now"
                            + " REFUND_FAILED. The Customer's money is in our Stripe balance: check"
                            + " Stripe first for another refund, then pay it back by hand and mark"
                            + " it REFUNDED_MANUALLY",
                    now.id(),
                    event.refundId(),
                    event.change(),
                    event.failureReason());
            return Outcome.REFUND_FAILED_LATE;
        }
        TopUpState state = topUps.find(topUp.id()).map(TopUp::state).orElse(now.state());
        TopUpState news = failed ? TopUpState.REFUND_FAILED : TopUpState.REFUNDED;
        if (ours && state.isAtOrAfter(news)) {
            return late(event, now.id(), state);
        }
        log.error(
                Alerts.ALERT,
                "Stripe event {} says refund {} {} but Top-up {} closed {} with refund {}. Check"
                        + " the payment {} in Stripe against the Wallet",
                event.eventId(),
                event.refundId(),
                event.change(),
                now.id(),
                state,
                now.refundId(),
                event.paymentIntentId());
        return Outcome.CONTRADICTS;
    }

    /** REFUNDED → REFUND_FAILED, guarded like every move; false if the row moved meanwhile. */
    private boolean failLate(TopUp topUp) {
        return topUps.move(
                topUp.id(),
                TopUpState.REFUNDED,
                TopUpState.REFUND_FAILED,
                Written.nothing(),
                Timestamps.now(clock));
    }

    private Outcome handle(PaymentChanged event) {
        UUID topUpId = event.topUpId();
        Optional<TopUp> found = topUpId == null ? Optional.empty() : topUps.find(topUpId);
        if (found.isEmpty()) {
            log.warn(
                    "Stripe event {} for {} names no Top-up of ours (top_up_id {})",
                    event.eventId(),
                    event.paymentIntentId(),
                    topUpId);
            return Outcome.UNKNOWN_TOP_UP;
        }
        TopUp topUp = found.get();
        if (!matches(topUp, event)) {
            log.error(
                    Alerts.ALERT,
                    "Stripe event {} ({}) contradicts Top-up {}: expected {} for {}, received"
                            + " {} for {}. Not signalled; check the PaymentIntent in Stripe",
                    event.eventId(),
                    event.type(),
                    topUp.id(),
                    topUp.amount(),
                    topUp.paymentIntentId(),
                    event.amountAsSent(),
                    event.paymentIntentId());
            return Outcome.MISMATCH;
        }
        if (saga.tell(topUp.id(), event.change(), event.paymentIntentId())) {
            return Outcome.SIGNALLED;
        }
        return afterTheWorkflow(topUp, event);
    }

    /** The PaymentIntent is the one we recorded, for exactly the Top-up's amount and currency. */
    private static boolean matches(TopUp topUp, PaymentChanged event) {
        return Objects.equals(topUp.paymentIntentId(), event.paymentIntentId())
                && topUp.amount().equals(event.amount());
    }

    /** A late event: the workflow closed, so the row has the final word. Re-read it. */
    private Outcome afterTheWorkflow(TopUp topUp, PaymentChanged event) {
        TopUpState state = topUps.find(topUp.id()).map(TopUp::state).orElse(topUp.state());
        TopUpState news =
                event.change() == Change.SUCCEEDED ? TopUpState.PAID : TopUpState.CANCELLED;
        if (state.isAtOrAfter(news)) {
            return late(event, topUp.id(), state);
        }
        log.error(
                Alerts.ALERT,
                "Stripe event {} says {} {} but Top-up {} closed {}. Check the PaymentIntent in"
                        + " Stripe against the Wallet",
                event.eventId(),
                event.paymentIntentId(),
                event.change(),
                topUp.id(),
                state);
        return Outcome.CONTRADICTS;
    }

    private static Outcome late(PaymentEvent event, UUID topUpId, TopUpState state) {
        log.info(
                "Stripe event {} arrived after Top-up {} closed {}; consistent",
                event.eventId(),
                topUpId,
                state);
        return Outcome.LATE;
    }

    private Outcome logged(
            PaymentEvent event,
            @Nullable String paymentIntentId,
            @Nullable UUID topUpId,
            Outcome outcome) {
        if (topUpId != null) {
            tracing.provider(topUpId);
        }
        eventLog.record(
                event.eventId(),
                event.type(),
                paymentIntentId,
                topUpId,
                outcome.name(),
                Timestamps.now(clock));
        return outcome;
    }
}
