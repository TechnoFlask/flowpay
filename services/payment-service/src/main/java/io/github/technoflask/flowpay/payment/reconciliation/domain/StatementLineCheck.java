package io.github.technoflask.flowpay.payment.reconciliation.domain;

import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.Line;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import java.util.Objects;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * Stripe → us (S-24.4): one line of Stripe's statement against the record that owns it, found by
 * the line's own id with no date filter (S-24.3). Empty when they agree.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class StatementLineCheck {

    /**
     * A charge, refund or refund failure against the Top-up its PaymentIntent names.
     *
     * @param topUp null if no Top-up has the line's PaymentIntent
     */
    public static Optional<Finding> ofTopUp(Line line, @Nullable TopUp topUp, Look look) {
        return switch (line.category()) {
            case CHARGE -> charge(line, topUp, look);
            case REFUND -> refund(line, topUp, look);
            case REFUND_FAILURE -> refundFailure(line, topUp, look);
            case DISPUTE, DISPUTE_REVERSAL ->
                    throw new IllegalArgumentException(
                            "A dispute line is checked against its Dispute: " + line.id());
        };
    }

    /**
     * A dispute movement against the Dispute it names.
     *
     * @param dispute null if we have no Dispute with the line's id
     */
    public static Optional<Finding> ofDispute(Line line, @Nullable Dispute dispute, Look look) {
        String reference = line.objectId();
        if (dispute == null) {
            return Optional.of(
                    Finding.mismatch(
                            reference,
                            FindingKind.DISPUTE_UNKNOWN,
                            "Stripe moved "
                                    + line.amount()
                                    + " for dispute "
                                    + reference
                                    + " ("
                                    + line.category()
                                    + "); we have no such Dispute"));
        }
        DisputeStatus status = dispute.status();
        String says =
                "Stripe moved "
                        + line.amount()
                        + " for dispute "
                        + reference
                        + " ("
                        + line.category()
                        + "); our Dispute is "
                        + status;
        return switch (line.category()) {
            case DISPUTE ->
                    switch (status) {
                        // Stripe turned the inquiry into a chargeback; our workflow is behind.
                        case INQUIRY ->
                                Optional.of(
                                        Finding.moving(
                                                reference,
                                                FindingKind.DISPUTE_STATUS_DIFFERS,
                                                look,
                                                says));
                        case DROPPED ->
                                Optional.of(
                                        Finding.mismatch(
                                                reference,
                                                FindingKind.DISPUTE_STATUS_DIFFERS,
                                                says));
                        case OPEN, WON, LOST -> amount(line, dispute);
                    };
            case DISPUTE_REVERSAL ->
                    switch (status) {
                        case WON -> amount(line, dispute);
                        // Won at Stripe; our workflow hasn't released the hold yet.
                        case INQUIRY, OPEN ->
                                Optional.of(
                                        Finding.moving(
                                                reference,
                                                FindingKind.DISPUTE_STATUS_DIFFERS,
                                                look,
                                                says));
                        case LOST, DROPPED ->
                                Optional.of(
                                        Finding.mismatch(
                                                reference,
                                                FindingKind.DISPUTE_STATUS_DIFFERS,
                                                says));
                    };
            case CHARGE, REFUND, REFUND_FAILURE ->
                    throw new IllegalArgumentException(
                            "A charge or refund line is checked against its Top-up: " + line.id());
        };
    }

    private static Optional<Finding> charge(Line line, @Nullable TopUp topUp, Look look) {
        String reference = Objects.requireNonNullElse(line.paymentIntentId(), line.objectId());
        if (topUp == null) {
            return Optional.of(
                    Finding.mismatch(
                            reference,
                            FindingKind.CHARGE_UNKNOWN,
                            "Stripe charged "
                                    + line.amount()
                                    + " on "
                                    + reference
                                    + "; no Top-up has this PaymentIntent"));
        }
        String says =
                "Stripe charged "
                        + line.amount()
                        + " on "
                        + reference
                        + "; Top-up "
                        + topUp.id()
                        + " is "
                        + topUp.state();
        return switch (Expected.charge(topUp.state())) {
            case NONE ->
                    Optional.of(Finding.mismatch(reference, FindingKind.CHARGE_UNEXPECTED, says));
            case MAY_ARRIVE ->
                    Optional.of(
                            Finding.moving(reference, FindingKind.CHARGE_UNEXPECTED, look, says));
            case YES -> amount(reference, line, topUp);
        };
    }

    private static Optional<Finding> refund(Line line, @Nullable TopUp topUp, Look look) {
        String reference = line.objectId();
        if (topUp == null) {
            return Optional.of(unknownRefund(line));
        }
        String says =
                "Stripe refunded "
                        + line.amount()
                        + " as "
                        + reference
                        + "; Top-up "
                        + topUp.id()
                        + " is "
                        + topUp.state()
                        + " and records refund "
                        + topUp.refundId();
        return switch (Expected.refund(topUp.state())) {
            case YES ->
                    reference.equals(topUp.refundId())
                            ? amount(reference, line, topUp)
                            : Optional.of(
                                    Finding.mismatch(
                                            reference, FindingKind.REFUND_UNEXPECTED, says));
            case MAY_ARRIVE ->
                    Optional.of(
                            Finding.moving(reference, FindingKind.REFUND_UNEXPECTED, look, says));
            case NONE ->
                    Optional.of(Finding.mismatch(reference, FindingKind.REFUND_UNEXPECTED, says));
        };
    }

    private static Optional<Finding> refundFailure(Line line, @Nullable TopUp topUp, Look look) {
        String reference = line.objectId();
        if (topUp == null) {
            return Optional.of(unknownRefund(line));
        }
        String says =
                "Stripe returned refund "
                        + reference
                        + "'s "
                        + line.amount()
                        + " to us; Top-up "
                        + topUp.id()
                        + " is "
                        + topUp.state()
                        + " and records refund "
                        + topUp.refundId();
        boolean sameRefund = topUp.refundId() == null || reference.equals(topUp.refundId());
        return switch (Expected.refundFailure(topUp.state())) {
            case YES ->
                    sameRefund
                            ? Optional.empty()
                            : Optional.of(
                                    Finding.mismatch(
                                            reference,
                                            FindingKind.REFUND_FAILURE_UNRECORDED,
                                            says));
            case MAY_ARRIVE ->
                    Optional.of(
                            Finding.moving(
                                    reference, FindingKind.REFUND_FAILURE_UNRECORDED, look, says));
            case NONE ->
                    Optional.of(
                            Finding.mismatch(
                                    reference, FindingKind.REFUND_FAILURE_UNRECORDED, says));
        };
    }

    private static Finding unknownRefund(Line line) {
        return Finding.mismatch(
                line.objectId(),
                FindingKind.REFUND_UNKNOWN,
                "Stripe moved "
                        + line.amount()
                        + " for refund "
                        + line.objectId()
                        + " ("
                        + line.category()
                        + ") on "
                        + line.paymentIntentId()
                        + "; no Top-up has this PaymentIntent");
    }

    /** Full charges and full refunds only: either is the Top-up's whole amount. */
    private static Optional<Finding> amount(String reference, Line line, TopUp topUp) {
        if (line.amount().matches(topUp.amount())) {
            return Optional.empty();
        }
        return Optional.of(
                Finding.mismatch(
                        reference,
                        FindingKind.AMOUNT_DIFFERS,
                        "Stripe's "
                                + line.category()
                                + " "
                                + reference
                                + " is "
                                + line.amount()
                                + "; Top-up "
                                + topUp.id()
                                + " is "
                                + topUp.amount()));
    }

    private static Optional<Finding> amount(Line line, Dispute dispute) {
        if (line.amount().matches(dispute.amount())) {
            return Optional.empty();
        }
        return Optional.of(
                Finding.mismatch(
                        line.objectId(),
                        FindingKind.AMOUNT_DIFFERS,
                        "Stripe's "
                                + line.category()
                                + " for dispute "
                                + line.objectId()
                                + " is "
                                + line.amount()
                                + "; our Dispute is "
                                + dispute.amount()));
    }
}
