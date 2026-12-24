package io.github.technoflask.flowpay.payment.dispute.workflow;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeActivities.Stored;
import io.github.technoflask.flowpay.payment.dispute.workflow.DisputeWorkflow.News;
import io.github.technoflask.flowpay.payment.shared.workflow.ActivityFailures;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.platform.Alerts;
import io.temporal.failure.ActivityFailure;
import io.temporal.workflow.Workflow;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

/**
 * What the Dispute workflow tells a human, and when (S-16.15, S-22.1, S-22.3, S-22.5). One place
 * for the wording, so the workflow reads as its steps. Workflow code: the logger stays quiet while
 * it replays, so each alert goes out once.
 *
 * <p>Every dispute alerts when it opens. A Top-up whose money never reached the Main Balance gets
 * no hold, so a human is told what it means for that Top-up when it settles and again when the
 * dispute closes, whichever way.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class DisputeAlerts {

    private static final Logger log = Workflow.getLogger(DisputeAlerts.class);

    static void opened(News news) {
        log.error(
                Alerts.ALERT,
                "Stripe dispute {} opened on Top-up {}: {} {} {}, reason {}. {} Evidence is due by"
                        + " {}",
                news.disputeId(),
                news.topUpId(),
                news.status(),
                news.amount(),
                news.currency(),
                news.reason(),
                news.status() == DisputeStatus.INQUIRY
                        ? "An inquiry: answer it in Stripe's dashboard, so it doesn't become a"
                                + " chargeback."
                        : "Answer it in Stripe's dashboard.",
                news.evidenceDueBy());
    }

    /** The Top-up has settled: what its state means for this dispute (S-22.1). */
    static void settled(News news, TopUpState state) {
        @Nullable String what =
                switch (state) {
                    case FUNDED -> null;
                    case REFUNDED, REFUNDED_MANUALLY ->
                            "was paid back ("
                                    + state
                                    + "): nothing held. Send the refund to Stripe as evidence,"
                                    + " or the dispute is lost and the Customer is paid twice";
                    case REFUND_FAILED ->
                            "has a failed refund (REFUND_FAILED): nothing held. We owe the"
                                    + " Customer, but the dispute is repaying them through their"
                                    + " bank: don't pay them by hand while it is open";
                    case DISPUTED ->
                            "was never credited (DISPUTED): nothing held. If we win, the Customer"
                                    + " is owed a refund";
                    case CANCELLED, FAILED, REFUSED ->
                            "is "
                                    + state
                                    + ": we never took its money, yet Stripe has a dispute on its"
                                    + " charge. Investigate";
                    case CREATED, AWAITING_PAYMENT, PAID, REFUNDING, REFUND_NEEDS_ATTENTION ->
                            throw new IllegalStateException(state + " hasn't settled");
                };
        if (what != null) {
            log.error(
                    Alerts.ALERT,
                    "Dispute {}: Top-up {} {}. Evidence is due by {}",
                    news.disputeId(),
                    news.topUpId(),
                    what,
                    news.evidenceDueBy());
        }
    }

    static void waitingForTopUp(News news, TopUpState state, int checks) {
        log.error(
                Alerts.ALERT,
                "Dispute {}: Top-up {} is still {} after {} checks; nothing is held until it"
                        + " settles",
                news.disputeId(),
                news.topUpId(),
                state,
                checks);
    }

    /**
     * The dispute closed WON or LOST, its money settled.
     *
     * @param skipped an operator settled a money step by hand
     */
    static void closed(
            News news, TopUpState state, DisputeStatus outcome, Stored stored, boolean skipped) {
        boolean won = outcome == DisputeStatus.WON;
        @Nullable String what =
                switch (state) {
                    case FUNDED -> funded(news, won, stored, skipped);
                    case REFUNDED, REFUNDED_MANUALLY ->
                            won
                                    ? "Stripe returned the money, and the Customer had their"
                                            + " refund: nothing owed either way"
                                    : "the Customer has been paid twice, by our refund and by the"
                                            + " chargeback: recover it from them";
                    case REFUND_FAILED ->
                            won
                                    ? "we still owe the Customer the Top-up: pay them by hand"
                                    : "their bank repaid them, so we no longer owe them: stop any"
                                            + " payment by hand";
                    case DISPUTED ->
                            won
                                    ? "the Customer never got the money: refund them now"
                                    : "the chargeback was the refund we owed: nothing to do";
                    case CANCELLED, FAILED, REFUSED -> "we never took its money. Investigate";
                    case CREATED, AWAITING_PAYMENT, PAID, REFUNDING, REFUND_NEEDS_ATTENTION ->
                            throw new IllegalStateException(state + " hasn't settled");
                };
        if (what == null) {
            log.info("Dispute {} {}: the hold is released", news.disputeId(), outcome);
            return;
        }
        log.error(
                Alerts.ALERT,
                "Dispute {} on Top-up {} ({}) closed {}: {}",
                news.disputeId(),
                news.topUpId(),
                state,
                outcome,
                what);
    }

    /** A late win (S-22.5): Stripe gave the money back after we forfeited the hold. */
    static void lateWin(News news, Stored stored) {
        log.error(
                Alerts.ALERT,
                "Dispute {} on Top-up {} went LOST → WON: Stripe returned the money. {}; nothing"
                        + " moved",
                news.disputeId(),
                news.topUpId(),
                stored.holdRan()
                        ? "The Customer is owed the forfeited " + held(news, stored) + " back"
                        : "Nothing was held, so the hold owes nothing back; check the Top-up");
    }

    /** A move the status table doesn't allow (S-22.5): nothing changes. */
    static void contradicts(News news, DisputeStatus ours, DisputeStatus reported) {
        log.error(
                Alerts.ALERT,
                "Dispute {}: Stripe reports {}, but it is {} here and can't move there; nothing"
                        + " done. Check it in Stripe",
                news.disputeId(),
                reported,
                ours);
    }

    static void unknownStatus(News news, String statusAsSent) {
        log.error(
                Alerts.ALERT,
                "Dispute {}: Stripe reports status {}, which we don't map; nothing done. Map it",
                news.disputeId(),
                statusAsSent);
    }

    static void fetchRefused(News news, String why) {
        log.error(
                Alerts.ALERT,
                "Dispute {}: Stripe refused to show it ({}); will ask again later",
                news.disputeId(),
                why);
    }

    /** A step nothing holds broke, so the workflow fails: nobody follows the dispute any more. */
    static void stopped(News news, ActivityFailure broken) {
        log.error(
                Alerts.ALERT,
                "Dispute {} on Top-up {}: its workflow stopped at a step that broke ({}), and"
                        + " may be holding the Customer's money. Fix the cause, then reset the"
                        + " workflow in Temporal to that step",
                news.disputeId(),
                news.topUpId(),
                ActivityFailures.describe(broken));
    }

    private static @Nullable String funded(News news, boolean won, Stored stored, boolean skipped) {
        if (skipped) {
            return "an operator settled a money step by hand; check the Wallet matches";
        }
        if (won) {
            return null;
        }
        return stored.holdRan()
                ? held(news, stored)
                        + " moved to Funding Clearing; shortfall "
                        + stored.shortfall()
                        + " "
                        + news.currency()
                        + " (Funding Clearing is short by it; ask the Customer for it)"
                : "nothing was held; Funding Clearing is short by the whole amount";
    }

    private static Money held(News news, Stored stored) {
        Currency currency = Currency.valueOf(news.currency());
        Money shortfall = Money.parse(String.valueOf(stored.shortfall()), currency);
        return Money.parse(news.amount(), currency).minus(shortfall);
    }
}
