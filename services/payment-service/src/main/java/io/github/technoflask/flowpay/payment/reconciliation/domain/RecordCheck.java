package io.github.technoflask.flowpay.payment.reconciliation.domain;

import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.Payment;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.Refund;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.RefundStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * Us → Stripe (S-24.4): one of our records against what Stripe says about it, looked up by its id
 * whichever day Stripe put it in. This is the direction that sees what Stripe's statement can't: a
 * Top-up we say was charged, with no charge behind it. Empty when they agree.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class RecordCheck {

    /**
     * A Top-up still PAID, checked against nothing at Stripe: both sides agree the card is charged,
     * so only its age gives it away. Funding takes seconds, so one still PAID on the day's second
     * look is stuck.
     */
    public static Optional<Finding> funding(TopUp topUp, Look look) {
        if (topUp.state() != TopUpState.PAID) {
            return Optional.empty();
        }
        String reference = String.valueOf(topUp.paymentIntentId());
        return Optional.of(
                Finding.moving(
                        reference,
                        FindingKind.CHARGE_NOT_FUNDED,
                        look,
                        "Top-up "
                                + topUp.id()
                                + " is PAID since "
                                + topUp.updatedAt()
                                + ": "
                                + topUp.amount()
                                + " charged on "
                                + reference
                                + ", its Wallet neither funded nor the card refunded"));
    }

    /** The PaymentIntent to ask Stripe about: the Top-up's, if its state says it was charged. */
    public static @Nullable String paymentToAsk(TopUp topUp) {
        return Expected.charge(topUp.state()) == Expected.YES ? topUp.paymentIntentId() : null;
    }

    /** The refund to ask Stripe about: the one the Top-up records, if any. */
    public static @Nullable String refundToAsk(TopUp topUp) {
        return topUp.refundId();
    }

    /**
     * A charged Top-up against its PaymentIntent at Stripe.
     *
     * @param atStripe null if Stripe has no such PaymentIntent
     */
    public static Optional<Finding> payment(TopUp topUp, @Nullable Payment atStripe) {
        String reference = String.valueOf(topUp.paymentIntentId());
        if (atStripe == null || !atStripe.succeeded()) {
            return Optional.of(
                    Finding.mismatch(
                            reference,
                            FindingKind.CHARGE_MISSING,
                            "Top-up "
                                    + topUp.id()
                                    + " is "
                                    + topUp.state()
                                    + " for "
                                    + topUp.amount()
                                    + "; Stripe has "
                                    + (atStripe == null
                                            ? "no such PaymentIntent"
                                            : "no succeeded payment")
                                    + " for "
                                    + reference));
        }
        if (atStripe.received().matches(topUp.amount())) {
            return Optional.empty();
        }
        return Optional.of(
                Finding.mismatch(
                        reference,
                        FindingKind.AMOUNT_DIFFERS,
                        "Stripe charged "
                                + atStripe.received()
                                + " on "
                                + reference
                                + "; Top-up "
                                + topUp.id()
                                + " is "
                                + topUp.amount()));
    }

    /**
     * The refund a Top-up records against the refund at Stripe.
     *
     * @param atStripe null if Stripe has no such refund
     */
    public static Optional<Finding> refund(TopUp topUp, @Nullable Refund atStripe, Look look) {
        String reference = String.valueOf(topUp.refundId());
        String says =
                "Top-up "
                        + topUp.id()
                        + " is "
                        + topUp.state()
                        + " with refund "
                        + reference
                        + "; Stripe says "
                        + (atStripe == null ? "no such refund" : atStripe.status());
        TopUpState state = topUp.state();
        if (state == TopUpState.REFUNDED) {
            if (atStripe == null) {
                return Optional.of(Finding.mismatch(reference, FindingKind.REFUND_MISSING, says));
            }
            return switch (atStripe.status()) {
                case SUCCEEDED -> amount(reference, topUp, atStripe);
                // Failed after succeeding: the refund.failed webhook moves the Top-up (S-21.6).
                case FAILED, CANCELED ->
                        Optional.of(
                                Finding.moving(
                                        reference,
                                        FindingKind.REFUND_FAILURE_UNRECORDED,
                                        look,
                                        says));
                case PENDING ->
                        Optional.of(Finding.mismatch(reference, FindingKind.REFUND_MISSING, says));
            };
        }
        // REFUND_FAILED and REFUNDED_MANUALLY: we owe or paid the Customer outside the refund.
        // A refund Stripe says succeeded would pay them twice.
        if (atStripe != null && atStripe.status() == RefundStatus.SUCCEEDED) {
            return Optional.of(Finding.mismatch(reference, FindingKind.REFUND_UNEXPECTED, says));
        }
        return Optional.empty();
    }

    /**
     * A Dispute of ours against Stripe's. A status Stripe is ahead on is in flight while ours is
     * still open: the Dispute workflow catches up (S-22.7).
     *
     * @param atStripe null if Stripe has no such dispute
     */
    public static Optional<Finding> dispute(
            Dispute ours, ProviderStatement.@Nullable Dispute atStripe, Look look) {
        String reference = ours.id();
        if (atStripe == null) {
            return Optional.of(
                    Finding.mismatch(
                            reference,
                            FindingKind.DISPUTE_MISSING,
                            "Our Dispute "
                                    + reference
                                    + " is "
                                    + ours.status()
                                    + " for "
                                    + ours.amount()
                                    + "; Stripe has no such dispute"));
        }
        if (!atStripe.amount().matches(ours.amount())) {
            return Optional.of(
                    Finding.mismatch(
                            reference,
                            FindingKind.AMOUNT_DIFFERS,
                            "Stripe's dispute "
                                    + reference
                                    + " is "
                                    + atStripe.amount()
                                    + "; our Dispute is "
                                    + ours.amount()));
        }
        if (atStripe.status() == ours.status()) {
            return Optional.empty();
        }
        String says =
                "Stripe's dispute "
                        + reference
                        + " is "
                        + atStripe.statusAsSent()
                        + "; our Dispute is "
                        + ours.status();
        return Optional.of(
                ours.status().isClosed()
                        ? Finding.mismatch(reference, FindingKind.DISPUTE_STATUS_DIFFERS, says)
                        : Finding.moving(
                                reference, FindingKind.DISPUTE_STATUS_DIFFERS, look, says));
    }

    private static Optional<Finding> amount(String reference, TopUp topUp, Refund atStripe) {
        if (atStripe.amount().matches(topUp.amount())) {
            return Optional.empty();
        }
        return Optional.of(
                Finding.mismatch(
                        reference,
                        FindingKind.AMOUNT_DIFFERS,
                        "Stripe's refund "
                                + reference
                                + " is "
                                + atStripe.amount()
                                + "; Top-up "
                                + topUp.id()
                                + " is "
                                + topUp.amount()));
    }
}
