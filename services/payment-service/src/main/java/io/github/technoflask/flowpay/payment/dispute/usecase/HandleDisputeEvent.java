package io.github.technoflask.flowpay.payment.dispute.usecase;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeEvents.DisputeChanged;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeEvents.DisputeEvent;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeEvents.MisroutedEvent;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeEvents.OtherEvent;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeEvents.UnreadableEvent;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeNews;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeSaga;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.persistence.PaymentEventLog;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.Alerts;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * What a verified dispute webhook means (S-16.12, S-22.6). Thin, like the top-up endpoint's
 * handler: find the Top-up by the disputed payment, check the event against it, start or wake the
 * dispute's workflow, log it. Every outcome is answered 200; only {@link
 * DisputeSaga.UnavailableException} escapes, so Stripe retries.
 *
 * <ol>
 *   <li>A payment or refund event, ticked on this endpoint by mistake → logged, a human alerted.
 *   <li>A dispute event without a dispute in it → logged, a human alerted.
 *   <li>Another dispute event ({@code updated}, {@code funds_*}) → logged; the workflow's fetch
 *       catches what it says (S-22.7).
 *   <li>No Top-up has the payment → logged, a human alerted. Not a dispute about a top-up of ours,
 *       so no record and no workflow (S-22.6 amended).
 *   <li>A status our mapping doesn't know → logged, a human alerted; nothing acts on a word it
 *       hasn't read.
 *   <li>Not in the Top-up's currency, or not a positive amount → logged, a human alerted. Stripe
 *       disputes in the charge's own currency, so this means our data or Stripe's is wrong. A
 *       disputed amount other than the Top-up's is fine: the hold is capped later.
 *   <li>Otherwise → Signal-With-Start the dispute's workflow.
 * </ol>
 *
 * <p>The log is written after the signal: if writing it fails, Stripe retries, and the repeated
 * signal changes nothing.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class HandleDisputeEvent {

    private final TopUpRepository topUps;
    private final DisputeSaga saga;
    private final PaymentEventLog eventLog;
    private final Clock clock;

    /** What was done with an event; also its {@code outcome} in the event log. */
    public enum Outcome {
        SIGNALLED,
        IGNORED,
        MISROUTED,
        UNREADABLE,
        UNKNOWN_TOP_UP,
        UNKNOWN_STATUS,
        MISMATCH
    }

    /**
     * @throws DisputeSaga.UnavailableException if the workflow engine can't be reached
     */
    public Outcome handle(DisputeEvent event) {
        return switch (event) {
            case OtherEvent other -> {
                log.info("Stripe event {} ({}) has no handler", other.eventId(), other.type());
                yield logged(
                        other.eventId(),
                        other.type(),
                        other.paymentIntentId(),
                        null,
                        Outcome.IGNORED);
            }
            case MisroutedEvent misrouted -> {
                log.error(
                        Alerts.ALERT,
                        "Stripe event {} ({}, payment {}) reached the dispute endpoint, but it"
                                + " belongs on the top-up endpoint: nothing done. Tick it on the"
                                + " top-up endpoint in Stripe's dashboard, then resend it there",
                        misrouted.eventId(),
                        misrouted.type(),
                        misrouted.paymentIntentId());
                yield logged(
                        misrouted.eventId(),
                        misrouted.type(),
                        misrouted.paymentIntentId(),
                        null,
                        Outcome.MISROUTED);
            }
            case UnreadableEvent unreadable -> {
                log.error(
                        Alerts.ALERT,
                        "Stripe event {} ({}) carries no dispute: nothing done. Look it up in"
                                + " Stripe's dashboard",
                        unreadable.eventId(),
                        unreadable.type());
                yield logged(
                        unreadable.eventId(), unreadable.type(), null, null, Outcome.UNREADABLE);
            }
            case DisputeChanged changed -> {
                String paymentIntentId = changed.paymentIntentId();
                @Nullable TopUp topUp =
                        paymentIntentId == null
                                ? null
                                : topUps.findByPaymentIntent(paymentIntentId).orElse(null);
                yield logged(
                        changed.eventId(),
                        changed.type(),
                        paymentIntentId,
                        topUp == null ? null : topUp.id(),
                        handle(changed, topUp));
            }
        };
    }

    /**
     * @param topUp the Top-up whose payment is disputed, or null if none of ours has it
     */
    private Outcome handle(DisputeChanged event, @Nullable TopUp topUp) {
        if (topUp == null) {
            log.error(
                    Alerts.ALERT,
                    "Stripe dispute {} ({}, {}) is on payment {}, which no Top-up of ours has:"
                            + " nothing held. Handle it in Stripe's dashboard; evidence is due by"
                            + " {}",
                    event.disputeId(),
                    event.statusAsSent(),
                    event.amountAsSent(),
                    event.paymentIntentId(),
                    event.evidenceDueBy());
            return Outcome.UNKNOWN_TOP_UP;
        }
        DisputeStatus status = event.status();
        if (status == null) {
            log.error(
                    Alerts.ALERT,
                    "Stripe dispute {} on Top-up {} has status {}, which we don't map: nothing"
                            + " done. Map it, then resend event {} from Stripe's dashboard",
                    event.disputeId(),
                    topUp.id(),
                    event.statusAsSent(),
                    event.eventId());
            return Outcome.UNKNOWN_STATUS;
        }
        Money amount = event.amount();
        if (amount == null || !inTheTopUpsCurrency(topUp, amount) || !amount.isPositive()) {
            log.error(
                    Alerts.ALERT,
                    "Stripe dispute {} disputes {} on Top-up {}, which was {}: nothing done."
                            + " Check payment {} in Stripe",
                    event.disputeId(),
                    event.amountAsSent(),
                    topUp.id(),
                    topUp.amount(),
                    event.paymentIntentId());
            return Outcome.MISMATCH;
        }
        saga.tell(
                new DisputeNews(
                        event.disputeId(),
                        // The Top-up was found by it, so it is there.
                        Objects.requireNonNull(event.paymentIntentId()),
                        topUp.id(),
                        amount,
                        event.reason(),
                        event.evidenceDueBy(),
                        status,
                        event.openedAt()));
        return Outcome.SIGNALLED;
    }

    /**
     * Always true while FlowPay holds one currency (a currency it doesn't hold has no amount at
     * all). Kept so that adding a second currency makes a mismatch an alert, not a foreign-key
     * failure on the Dispute record.
     */
    private static boolean inTheTopUpsCurrency(TopUp topUp, Money amount) {
        return topUp.amount().currency() == amount.currency();
    }

    private Outcome logged(
            String eventId,
            String type,
            @Nullable String paymentIntentId,
            @Nullable UUID topUpId,
            Outcome outcome) {
        eventLog.record(
                eventId, type, paymentIntentId, topUpId, outcome.name(), Timestamps.now(clock));
        return outcome;
    }
}
