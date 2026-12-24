package io.github.technoflask.flowpay.payment.dispute.usecase;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeNews;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.dispute.persistence.DisputeRepository;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Clock;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The Dispute record, moved by its workflow (S-22.4, S-22.6): workflow code can't touch the
 * database, since it replays. Every write is idempotent and answers with the record as stored, so a
 * retry, or a run that lost a race to another, carries on from what is really there.
 *
 * <p>A move the domain refuses, or a dispute that isn't there, is a {@link
 * DisputeConflictException}: a bug, never business.
 *
 * <p>A write that changes the status publishes that status's event ({@link DisputeStatusEvents}) in
 * the same transaction. Only the write that really changed it does: a retry, or the loser of a
 * race, finds the status already there and publishes nothing.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class AdvanceDispute {

    private final DisputeRepository disputes;
    private final TopUpRepository topUps;
    private final Outbox outbox;
    private final Clock clock;

    /**
     * @param dispute as stored now
     * @param isNew whether this call created it; the opening alert goes out once
     */
    public record Recorded(Dispute dispute, boolean isNew) {}

    /**
     * Records the dispute unless it is recorded already. One first seen LOST is recorded OPEN: it
     * becomes LOST only after its forfeit has run (S-22.4 amended).
     */
    @Transactional
    public Recorded record(DisputeNews news) {
        DisputeStatus first =
                news.status() == DisputeStatus.LOST ? DisputeStatus.OPEN : news.status();
        boolean isNew =
                disputes.insertIfNew(
                        Dispute.open(
                                news.disputeId(),
                                news.paymentIntentId(),
                                news.topUpId(),
                                news.amount(),
                                news.reason(),
                                news.evidenceDueBy(),
                                first,
                                news.openedAt(),
                                Timestamps.now(clock)));
        Dispute stored = find(news.disputeId());
        if (isNew) {
            publish(stored);
        }
        return new Recorded(stored, isNew);
    }

    /** The disputed Top-up as it is now: the hold follows its state (S-22.1). */
    public TopUp topUp(UUID topUpId) {
        return topUps.find(topUpId)
                .orElseThrow(() -> new DisputeConflictException("No Top-up " + topUpId));
    }

    /** Records what the hold held; the first recorded stays (a retry changes nothing). */
    public Dispute held(String disputeId, Money held) {
        Dispute dispute = find(disputeId);
        if (dispute.hasHold()) {
            return dispute;
        }
        try {
            disputes.recordShortfall(dispute.held(held, Timestamps.now(clock)));
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new DisputeConflictException(e.getMessage());
        }
        return find(disputeId);
    }

    /** Moves the status; already there changes nothing. */
    @Transactional
    public Dispute move(String disputeId, DisputeStatus target) {
        Dispute dispute = find(disputeId);
        if (dispute.status() == target) {
            return dispute;
        }
        Dispute moved;
        try {
            moved = dispute.moveTo(target, Timestamps.now(clock));
        } catch (IllegalStateException e) {
            throw new DisputeConflictException(e.getMessage());
        }
        if (disputes.move(dispute.status(), moved)) {
            publish(moved);
        }
        return find(disputeId);
    }

    private void publish(Dispute reached) {
        DisputeStatusEvents.reached(reached).ifPresent(outbox::append);
    }

    private Dispute find(String disputeId) {
        return disputes.find(disputeId)
                .orElseThrow(() -> new DisputeConflictException("No dispute " + disputeId));
    }
}
