package io.github.technoflask.flowpay.payment.dispute.usecase;

import io.github.technoflask.flowpay.contracts.events.payment.DisputeLost;
import io.github.technoflask.flowpay.contracts.events.payment.DisputeOpened;
import io.github.technoflask.flowpay.contracts.events.payment.DisputeWon;
import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * A dispute's status as the events other services read (ADR-0011): the mapping from the domain to
 * the published contracts, kept out of {@link AdvanceDispute}. Not {@code DisputeEvents}, which is
 * the inbound webhook port.
 *
 * <p>One event per status, never per move: whatever the dispute came from, reaching OPEN is {@link
 * DisputeOpened}, WON is {@link DisputeWon}, LOST is {@link DisputeLost}. An inquiry and a dropped
 * dispute have none.
 *
 * <p>On topic {@code flowpay.payment.dispute}, keyed by the disputed Top-up: a dispute belongs to
 * one Top-up, so its events share a partition and stay in order. Keyed by the Top-up rather than
 * the dispute because the outbox's key is a UUID and Stripe's dispute id isn't one.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class DisputeStatusEvents {

    static final String AGGREGATE_TYPE = "dispute";

    /** The event for the status {@code dispute} has just reached, if that status has one. */
    static Optional<OutboxEvent> reached(Dispute dispute) {
        String id = dispute.id();
        String amount = dispute.amount().toPlainString();
        String currency = dispute.amount().currency().name();
        return switch (dispute.status()) {
            case OPEN ->
                    event(
                            dispute,
                            DisputeOpened.TYPE,
                            DisputeOpened.VERSION,
                            new DisputeOpened(id, amount, currency));
            case WON ->
                    event(
                            dispute,
                            DisputeWon.TYPE,
                            DisputeWon.VERSION,
                            new DisputeWon(id, amount, currency));
            case LOST ->
                    event(
                            dispute,
                            DisputeLost.TYPE,
                            DisputeLost.VERSION,
                            new DisputeLost(id, amount, currency));
            case INQUIRY, DROPPED -> Optional.empty();
        };
    }

    private static Optional<OutboxEvent> event(
            Dispute dispute, String type, int version, Object payload) {
        return Optional.of(
                new OutboxEvent(AGGREGATE_TYPE, dispute.topUpId(), type, version, payload));
    }
}
