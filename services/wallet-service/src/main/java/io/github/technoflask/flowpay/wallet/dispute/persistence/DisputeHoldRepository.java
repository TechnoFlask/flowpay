package io.github.technoflask.flowpay.wallet.dispute.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.DisputeHold.DISPUTE_HOLD;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHold;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHoldStatus;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.DisputeHoldRecord;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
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
 * skipped, and a second dispute for one Funding ({@code uq_dispute_hold_funding}) is never a second
 * hold. Both are bugs.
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
                .set(DISPUTE_HOLD.CURRENCY, hold.disputedAmount().currency())
                .set(DISPUTE_HOLD.DISPUTED_AMOUNT, hold.disputedAmount().amount())
                .set(DISPUTE_HOLD.HELD_AMOUNT, hold.heldAmount().amount())
                .set(DISPUTE_HOLD.STATUS, hold.status())
                .set(DISPUTE_HOLD.HOLD_JOURNAL_ENTRY_ID, hold.holdJournalEntryId())
                .set(DISPUTE_HOLD.RESOLUTION_JOURNAL_ENTRY_ID, hold.resolutionJournalEntryId())
                .set(DISPUTE_HOLD.HELD_AT, Timestamps.stored(hold.heldAt()))
                .set(DISPUTE_HOLD.RESOLVED_AT, resolvedAt(hold))
                .execute();
    }

    /** The hold for this dispute, as committed; no lock. */
    public Optional<DisputeHold> find(String disputeId) {
        return dsl.selectFrom(DISPUTE_HOLD)
                .where(DISPUTE_HOLD.DISPUTE_ID.eq(disputeId))
                .fetchOptional(DisputeHoldRepository::hold);
    }

    /** The hold on this Funding, under whichever dispute, as committed; no lock. */
    public Optional<DisputeHold> findForFunding(UUID fundingId) {
        return dsl.selectFrom(DISPUTE_HOLD)
                .where(DISPUTE_HOLD.FUNDING_ID.eq(fundingId))
                .fetchOptional(DisputeHoldRepository::hold);
    }

    /**
     * Writes the outcome of a hold that has just left HELD, only if the stored row is still HELD.
     *
     * @return false if the stored row was no longer HELD (or missing), so nothing was written
     */
    public boolean resolve(DisputeHold resolved) {
        int updated =
                dsl.update(DISPUTE_HOLD)
                        .set(DISPUTE_HOLD.STATUS, resolved.status())
                        .set(
                                DISPUTE_HOLD.RESOLUTION_JOURNAL_ENTRY_ID,
                                resolved.resolutionJournalEntryId())
                        .set(DISPUTE_HOLD.RESOLVED_AT, resolvedAt(resolved))
                        .where(DISPUTE_HOLD.DISPUTE_ID.eq(resolved.disputeId()))
                        .and(DISPUTE_HOLD.STATUS.eq(DisputeHoldStatus.HELD))
                        .execute();
        return updated == 1;
    }

    /** One row as a hold; shared with {@link DisputeHoldActivityQuery}. */
    static DisputeHold hold(DisputeHoldRecord row) {
        Currency currency = row.getCurrency();
        return new DisputeHold(
                row.getDisputeId(),
                row.getFundingId(),
                row.getWalletId(),
                new Money(row.getDisputedAmount(), currency),
                new Money(row.getHeldAmount(), currency),
                row.getStatus(),
                row.getHoldJournalEntryId(),
                row.getResolutionJournalEntryId(),
                row.getHeldAt(),
                row.getResolvedAt());
    }

    private static @Nullable Instant resolvedAt(DisputeHold hold) {
        Instant resolvedAt = hold.resolvedAt();
        return resolvedAt == null ? null : Timestamps.stored(resolvedAt);
    }
}
