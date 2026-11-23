package io.github.technoflask.flowpay.wallet.dispute.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.DisputeHold.DISPUTE_HOLD;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHold;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHoldStatus;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.DisputeHoldRecord;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes {@code dispute_hold}. Facts only: the use cases decide what a status means.
 *
 * <p>A hold is written twice at most: inserted HELD, then resolved once. No row lock of its own:
 * every move first locks the whole Wallet, which serialises all of that Wallet's holds (a {@code
 * FOR UPDATE} on a row that does not exist yet would lock nothing). The insert has no {@code ON
 * CONFLICT}: a second row for one dispute ({@code pk_dispute_hold}) means the Wallet lock was
 * skipped, a bug.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class DisputeHoldRepository {

    private final DSLContext dsl;

    public void insert(DisputeHold hold) {
        dsl.insertInto(DISPUTE_HOLD)
                .set(DISPUTE_HOLD.DISPUTE_ID, hold.disputeId())
                .set(DISPUTE_HOLD.FUNDING_ID, hold.fundingId())
                .set(DISPUTE_HOLD.WALLET_ID, hold.walletId())
                .set(DISPUTE_HOLD.CURRENCY, hold.disputedAmount().currency().name())
                .set(DISPUTE_HOLD.DISPUTED_AMOUNT, hold.disputedAmount().amount())
                .set(DISPUTE_HOLD.HELD_AMOUNT, hold.heldAmount().amount())
                .set(DISPUTE_HOLD.STATUS, hold.status().name())
                .set(DISPUTE_HOLD.HOLD_JOURNAL_ENTRY_ID, hold.holdJournalEntryId())
                .set(DISPUTE_HOLD.RESOLUTION_JOURNAL_ENTRY_ID, hold.resolutionJournalEntryId())
                .set(DISPUTE_HOLD.HELD_AT, Timestamps.toColumn(hold.heldAt()))
                .set(DISPUTE_HOLD.RESOLVED_AT, resolvedAt(hold))
                .execute();
    }

    /** The hold for this dispute, as committed; no lock. */
    public Optional<DisputeHold> find(String disputeId) {
        return dsl.selectFrom(DISPUTE_HOLD)
                .where(DISPUTE_HOLD.DISPUTE_ID.eq(disputeId))
                .fetchOptional(DisputeHoldRepository::hold);
    }

    /**
     * Writes the outcome of a hold that has just left HELD, guarded by {@code status = 'HELD'} in
     * the database too.
     *
     * @return false if the stored row was no longer HELD (or missing), so nothing was written
     */
    public boolean resolve(DisputeHold resolved) {
        if (resolved.status() == DisputeHoldStatus.HELD) {
            throw new IllegalArgumentException(
                    "Dispute hold " + resolved.disputeId() + " is still HELD");
        }
        int updated =
                dsl.update(DISPUTE_HOLD)
                        .set(DISPUTE_HOLD.STATUS, resolved.status().name())
                        .set(
                                DISPUTE_HOLD.RESOLUTION_JOURNAL_ENTRY_ID,
                                resolved.resolutionJournalEntryId())
                        .set(DISPUTE_HOLD.RESOLVED_AT, resolvedAt(resolved))
                        .where(DISPUTE_HOLD.DISPUTE_ID.eq(resolved.disputeId()))
                        .and(DISPUTE_HOLD.STATUS.eq(DisputeHoldStatus.HELD.name()))
                        .execute();
        return updated == 1;
    }

    /** One row as a hold; shared with {@link DisputeHoldActivityQuery}. */
    static DisputeHold hold(DisputeHoldRecord row) {
        Currency currency = Currency.valueOf(row.getCurrency());
        OffsetDateTime resolvedAt = row.getResolvedAt();
        return new DisputeHold(
                row.getDisputeId(),
                row.getFundingId(),
                row.getWalletId(),
                new Money(row.getDisputedAmount(), currency),
                new Money(row.getHeldAmount(), currency),
                DisputeHoldStatus.valueOf(row.getStatus()),
                row.getHoldJournalEntryId(),
                row.getResolutionJournalEntryId(),
                row.getHeldAt().toInstant(),
                resolvedAt == null ? null : resolvedAt.toInstant());
    }

    private static @Nullable OffsetDateTime resolvedAt(DisputeHold hold) {
        Instant resolvedAt = hold.resolvedAt();
        return resolvedAt == null ? null : Timestamps.toColumn(resolvedAt);
    }
}
