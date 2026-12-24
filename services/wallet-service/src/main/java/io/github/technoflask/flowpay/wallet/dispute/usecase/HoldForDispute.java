package io.github.technoflask.flowpay.wallet.dispute.usecase;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.dispute.domain.DisputeHold;
import io.github.technoflask.flowpay.wallet.dispute.outbox.DisputeHoldEvents;
import io.github.technoflask.flowpay.wallet.dispute.persistence.DisputeHoldRepository;
import io.github.technoflask.flowpay.wallet.dispute.usecase.exception.DisputeHoldMismatchException;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.funding.protocol.FindFunding;
import io.github.technoflask.flowpay.wallet.funding.protocol.FundingNotFoundException;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccount;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.protocol.PostToLedger;
import io.github.technoflask.flowpay.wallet.wallet.protocol.FindWallet;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Holds back a disputed top-up's money: moves {@code min(disputed, Main Balance)} from the Main
 * Balance to the Wallet's Disputed account and records the hold, keyed by the dispute id.
 *
 * <p>In one transaction, {@link #hold} runs these steps:
 *
 * <ol>
 *   <li>find the top-up's Funding and check the request against it: Completed (the hold follows the
 *       money, so payment-service asks only for a FUNDED Top-up), the same currency, and no more
 *       than was funded. A Completed Funding never changes, so no lock is needed to read it;
 *   <li>lock the whole Wallet. This comes before looking for the hold: {@code FOR UPDATE} on a row
 *       that doesn't exist locks nothing, so two first holds would both find none and both hold.
 *       Every hold, release and forfeit of the Wallet queues on this lock;
 *   <li>if the dispute already has a hold, return it: a retry. It is never measured again, so money
 *       that arrived since stays spendable (the hold never grows);
 *   <li>otherwise measure the hold against the Main Balance as locked, post it (unless it is zero,
 *       when the Customer had already spent the money), insert the hold, and, if it held money,
 *       append {@code DisputeHoldPlaced} so the owner is told. A retry appends nothing.
 * </ol>
 *
 * <p>The Wallet's status is not checked: the hold runs on a FROZEN or CLOSED Wallet too. It moves
 * money between the Customer's own accounts, and whatever a closed Wallet still holds is what we
 * would otherwise pay out.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class HoldForDispute {

    private final FindFunding findFunding;
    private final FindWallet findWallet;
    private final DisputeHoldRepository holds;
    private final PostToLedger ledger;
    private final Outbox outbox;
    private final Clock clock;

    /**
     * @param disputeId Stripe's dispute id, which keys the hold
     * @param topUpId the disputed top-up, which is its Funding's id
     * @param disputed what Stripe took back
     * @return the hold: new, or the one an earlier run placed
     * @throws FundingNotFoundException if no Funding has this top-up id; nothing is written
     * @throws DisputeHoldMismatchException if the request contradicts the Funding or the stored
     *     hold; nothing is written
     */
    @Transactional
    public DisputeHold hold(String disputeId, UUID topUpId, Money disputed) {
        Funding funding =
                findFunding.byId(topUpId).orElseThrow(() -> new FundingNotFoundException(topUpId));
        requireHoldable(disputeId, funding, disputed);
        UUID walletId = funding.walletId();

        LockedLedgerAccounts locked =
                ledger.lockWithWholeWallet(walletId, List.of(), disputed.currency());
        Optional<DisputeHold> existing = holds.find(disputeId);
        if (existing.isPresent()) {
            return retried(existing.get(), topUpId, disputed);
        }
        requireNoOtherDispute(disputeId, topUpId);
        // Taken once the lock is held, so it is never earlier than a movement that committed first.
        Instant now = Timestamps.now(clock);
        LedgerAccount main = locked.mainBalanceOf(walletId);
        Money held = DisputeHold.amountFor(disputed, main.balance());
        UUID entryId = held.isZero() ? null : moveIn(locked, main, held, now);
        DisputeHold hold =
                DisputeHold.place(disputeId, topUpId, walletId, disputed, held, entryId, now);
        holds.insert(hold);
        if (hold.holdsMoney()) {
            outbox.append(DisputeHoldEvents.placed(hold, funding, findWallet.byId(walletId)));
        }
        log.info("Dispute {} holds {} of {} in Wallet {}", disputeId, held, disputed, walletId);
        return hold;
    }

    private static void requireHoldable(String disputeId, Funding funding, Money disputed) {
        if (funding.status() != FundingStatus.COMPLETED) {
            throw new DisputeHoldMismatchException(
                    "Dispute "
                            + disputeId
                            + " is on Funding "
                            + funding.id()
                            + ", which is "
                            + funding.status()
                            + ", not Completed");
        }
        // The currency first: exceeds refuses to compare two currencies.
        if (disputed.currency() != funding.amount().currency()
                || disputed.exceeds(funding.amount())) {
            throw new DisputeHoldMismatchException(
                    "Dispute "
                            + disputeId
                            + " is for "
                            + disputed
                            + ", but Funding "
                            + funding.id()
                            + " was "
                            + funding.amount());
        }
    }

    /**
     * A top-up is one card charge, and Stripe opens at most one dispute per charge, so a second
     * dispute id on the same Funding contradicts what we know ({@code uq_dispute_hold_funding}).
     * Read under the Wallet's lock, which every hold of the Funding's Wallet takes first.
     */
    private void requireNoOtherDispute(String disputeId, UUID topUpId) {
        Optional<DisputeHold> other = holds.findForFunding(topUpId);
        if (other.isPresent()) {
            throw new DisputeHoldMismatchException(
                    "Dispute "
                            + disputeId
                            + " is on Funding "
                            + topUpId
                            + ", which dispute "
                            + other.get().disputeId()
                            + " already holds");
        }
    }

    /** A retry must repeat the first request; anything else is not the same hold. */
    private static DisputeHold retried(DisputeHold existing, UUID topUpId, Money disputed) {
        if (!existing.fundingId().equals(topUpId) || !existing.disputedAmount().equals(disputed)) {
            throw new DisputeHoldMismatchException(
                    "Dispute "
                            + existing.disputeId()
                            + " already holds for "
                            + existing.disputedAmount()
                            + " on Funding "
                            + existing.fundingId());
        }
        log.info("Dispute {} already has its hold; returning it", existing.disputeId());
        return existing;
    }

    private UUID moveIn(LockedLedgerAccounts locked, LedgerAccount main, Money held, Instant now) {
        UUID disputedAccountId = locked.disputedOf(main.walletId()).id();
        JournalEntry entry = JournalEntry.move(held, main.id(), disputedAccountId, now);
        ledger.post(locked, entry);
        return entry.id();
    }
}
