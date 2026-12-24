package io.github.technoflask.flowpay.wallet.dispute.usecase;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHold;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHoldStatus;
import io.github.technoflask.flowpay.wallet.dispute.outbox.DisputeHoldEvents;
import io.github.technoflask.flowpay.wallet.dispute.persistence.DisputeHoldRepository;
import io.github.technoflask.flowpay.wallet.dispute.usecase.exception.DisputeHoldConflictException;
import io.github.technoflask.flowpay.wallet.dispute.usecase.exception.DisputeHoldNotFoundException;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.protocol.FindFunding;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.protocol.PostToLedger;
import io.github.technoflask.flowpay.wallet.wallet.protocol.FindWallet;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Ends a dispute hold once the dispute is decided: {@link #release} on a win moves the held money
 * from the Disputed account back to the Main Balance; {@link #forfeit} on a loss moves it to
 * Funding Clearing, undoing that top-up's Funding in our books (Stripe already took the money).
 *
 * <p>In one transaction:
 *
 * <ol>
 *   <li>find the hold, unlocked, to learn its Wallet and amount, which never change;
 *   <li>lock the whole Wallet (and Funding Clearing, for a forfeit that moves money), then read the
 *       hold again under that lock: every move of the Wallet's holds takes it first;
 *   <li>already resolved the same way: return it, a retry. Resolved the other way: a bug, throw;
 *   <li>otherwise move the held amount (nothing for a zero hold), mark the hold resolved, and, if
 *       it held money, append {@code DisputeHoldReleased} or {@code DisputeHoldForfeited} so the
 *       owner is told. A retry appends nothing.
 * </ol>
 *
 * <p>The Wallet's status is not checked: the money is the Customer's own (release) or settles with
 * Funding Clearing (forfeit), whatever the Wallet's state.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class ResolveDisputeHold {

    private final DisputeHoldRepository holds;
    private final PostToLedger ledger;
    private final FindFunding findFunding;
    private final FindWallet findWallet;
    private final Outbox outbox;
    private final Clock clock;

    /**
     * The dispute was won: the held money goes back to the Main Balance.
     *
     * @throws DisputeHoldNotFoundException if the dispute has no hold; nothing is written
     * @throws DisputeHoldConflictException if the hold was forfeited; nothing is written
     */
    @Transactional
    public DisputeHold release(String disputeId) {
        return resolve(disputeId, DisputeHoldStatus.RELEASED);
    }

    /**
     * The dispute was lost: the held money goes to Funding Clearing.
     *
     * @throws DisputeHoldNotFoundException if the dispute has no hold; nothing is written
     * @throws DisputeHoldConflictException if the hold was released; nothing is written
     */
    @Transactional
    public DisputeHold forfeit(String disputeId) {
        return resolve(disputeId, DisputeHoldStatus.FORFEITED);
    }

    private DisputeHold resolve(String disputeId, DisputeHoldStatus outcome) {
        DisputeHold found =
                holds.find(disputeId)
                        .orElseThrow(() -> new DisputeHoldNotFoundException(disputeId));
        Currency currency = found.heldAmount().currency();
        UUID clearing =
                outcome == DisputeHoldStatus.FORFEITED && found.holdsMoney()
                        ? ledger.systemAccountId(LedgerAccountKind.FUNDING_CLEARING, currency)
                        : null;
        LockedLedgerAccounts locked =
                ledger.lockWithWholeWallet(
                        found.walletId(),
                        clearing == null ? List.of() : List.of(clearing),
                        currency);
        DisputeHold hold =
                holds.find(disputeId)
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Dispute hold " + disputeId + " disappeared"));
        if (hold.status() == outcome) {
            log.info("Dispute hold {} is already {}; returning it", disputeId, outcome);
            return hold;
        }
        if (hold.status() != DisputeHoldStatus.HELD) {
            throw new DisputeHoldConflictException(disputeId, hold.status(), outcome);
        }

        Instant now = Timestamps.now(clock);
        UUID entryId = hold.holdsMoney() ? moveOut(hold, locked, clearing, now) : null;
        DisputeHold resolved =
                outcome == DisputeHoldStatus.RELEASED
                        ? hold.release(entryId, now)
                        : hold.forfeit(entryId, now);
        if (!holds.resolve(resolved)) {
            throw new IllegalStateException(
                    "Dispute hold " + disputeId + " left HELD under its Wallet's lock");
        }
        if (resolved.holdsMoney()) {
            outbox.append(
                    DisputeHoldEvents.resolved(
                            resolved, fundingOf(resolved), findWallet.byId(resolved.walletId())));
        }
        log.info(
                "Dispute hold {} {}: {} from Wallet {}",
                disputeId,
                outcome,
                hold.heldAmount(),
                hold.walletId());
        return resolved;
    }

    /** The disputed top-up's Funding, which the hold's foreign key guarantees. */
    private Funding fundingOf(DisputeHold hold) {
        return findFunding
                .byId(hold.fundingId())
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Dispute hold " + hold.disputeId() + " has no Funding"));
    }

    /**
     * Disputed account → Main Balance on a release, → Funding Clearing on a forfeit.
     *
     * @param clearing locked Funding Clearing; set exactly for a forfeit
     */
    private UUID moveOut(
            DisputeHold hold, LockedLedgerAccounts locked, @Nullable UUID clearing, Instant now) {
        UUID from = locked.disputedOf(hold.walletId()).id();
        UUID to = clearing != null ? clearing : locked.mainBalanceOf(hold.walletId()).id();
        JournalEntry entry = JournalEntry.move(hold.heldAmount(), from, to, now);
        ledger.post(locked, entry);
        return entry.id();
    }
}
