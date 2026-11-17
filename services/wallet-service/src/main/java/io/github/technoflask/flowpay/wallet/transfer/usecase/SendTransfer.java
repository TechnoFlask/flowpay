package io.github.technoflask.flowpay.wallet.transfer.usecase;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.platform.tracing.SpanAttributes;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.domain.WindowTotals;
import io.github.technoflask.flowpay.wallet.limit.persistence.LimitTierRepository;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferChecks;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferRepository;
import io.github.technoflask.flowpay.wallet.transfer.usecase.exception.HandleNotFoundException;
import io.github.technoflask.flowpay.wallet.transfer.usecase.exception.SelfTransferException;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import io.github.technoflask.flowpay.wallet.wallet.usecase.exception.WalletNotProvisionedException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sends money from the caller's Main Balance to the Wallet with the recipient's Handle: sender's
 * Main Balance −, recipient's Main Balance +, in one Journal Entry.
 *
 * <p>In one transaction, after the caller's idempotency key, {@link #send} runs these steps:
 *
 * <ol>
 *   <li>{@code findParties}: the caller's Wallet and the recipient's by their current Handle, with
 *       their Limit Tiers; refuse sending to yourself. None of these is a Transfer: each throws,
 *       and nothing is kept;
 *   <li>Decline above the sender's Transfer Maximum, which needs no lock;
 *   <li>{@code lockAccounts}: the sender's Main Balance and every one of the recipient's Customer
 *       Ledger Accounts, in one call, in ascending id order (ADR-0006), so two Transfers between
 *       the same Wallets in opposite directions queue instead of deadlocking. All of the
 *       recipient's, so what they hold, which the Balance Cap is checked against, cannot change;
 *   <li>{@code factsUnderLocks}: both Wallets' statuses, the sender's balance and Outflow, the
 *       recipient's Inflow and holding, read under those locks, for {@link TransferChecks}: every
 *       sender-side check before any recipient-side one;
 *   <li>{@code complete} or {@code decline}: record the outcome and append its event.
 * </ol>
 *
 * Either outcome tags the request's span with {@value #TRANSFER_ID_ATTRIBUTE}, so the Transfer's
 * trace, which continues into notification-service through the outbox, can be found in Tempo by its
 * ID.
 *
 * <p>A Declined Transfer is a committed outcome, returned rather than thrown, so it shows in the
 * sender's Activity and a retry replays it.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class SendTransfer {

    /** The span attribute holding the Transfer's ID. */
    public static final String TRANSFER_ID_ATTRIBUTE = "flowpay.transfer.id";

    private final WalletRepository wallets;
    private final LimitTierRepository limitTiers;
    private final WindowTotals windowTotals;
    private final Ledger ledger;
    private final TransferRepository transfers;
    private final Outbox outbox;
    private final SpanAttributes spanAttributes;
    private final Clock clock;

    public sealed interface Result {
        Transfer transfer();
    }

    /** The money is in the recipient's Main Balance. */
    public record Completed(Transfer transfer) implements Result {}

    /** Nothing moved; the Transfer is recorded with its precise reason. */
    public record Declined(Transfer transfer) implements Result {

        /** What the sender may be told. */
        public SenderDecline decline() {
            return transfer.senderDecline().orElseThrow();
        }
    }

    /**
     * The two Wallets of a Transfer and their Limit Tiers, found before anything is locked. A tier
     * changes only by migration, so reading it unlocked is safe.
     */
    private record Parties(
            Wallet sender, LimitTier senderTier, Wallet recipient, LimitTier recipientTier) {}

    /**
     * The sender's Main Balance and all of the recipient's Customer Ledger Accounts, locked and
     * read under their locks.
     *
     * @param recipientAccountId the recipient's Main Balance, where the money lands
     */
    private record LockedAccounts(
            UUID senderAccountId, UUID recipientAccountId, LockedLedgerAccounts locked) {

        Money senderBalance() {
            return locked.get(senderAccountId).balance();
        }
    }

    /** One read when both Wallets share a tier, as every Wallet does in M2. */
    private LimitTier recipientTier(Wallet sender, LimitTier senderTier, Wallet recipient) {
        return recipient.limitTier().equals(sender.limitTier())
                ? senderTier
                : limitTiers.get(recipient.limitTier());
    }

    /**
     * @param amount positive; the API validates it first
     * @param note the sender's note, or null for none
     * @throws WalletNotProvisionedException if the caller has no Wallet
     * @throws HandleNotFoundException if no Wallet has this Handle as its current one
     * @throws SelfTransferException if the Handle is the caller's own
     * @throws IllegalArgumentException if the amount is not positive or not in the Wallets'
     *     currency
     */
    @Transactional
    public Result send(
            UUID customerId, Handle recipientHandle, Money amount, @Nullable TransferNote note) {
        requirePositive(amount);
        Parties parties = findParties(customerId, recipientHandle);
        Optional<TransferDecline> tooLarge =
                TransferChecks.beforeLocks(amount, parties.senderTier());
        if (tooLarge.isPresent()) {
            // No lock is taken, so this one instant is not ordered against the sender's locked
            // Transfers. It never counts towards a Limit (it is Declined); only the sender's own
            // Activity could list it a moment out of commit order.
            return decline(parties, amount, note, tooLarge.get(), Timestamps.now(clock));
        }

        LockedAccounts accounts = lockAccounts(parties, amount);
        // Taken once the locks are held, so it is the instant of the decision: a Transfer that
        // waited on a lock is never dated before one that committed ahead of it (the Limit Window
        // and Activity's paging both go by it).
        Instant now = Timestamps.now(clock);

        Optional<TransferDecline> failure =
                TransferChecks.firstFailure(factsUnderLocks(parties, accounts, amount, now));
        if (failure.isPresent()) {
            return decline(parties, amount, note, failure.get(), now);
        }
        return complete(parties, accounts, amount, note, now);
    }

    private static void requirePositive(Money amount) {
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("A Transfer's amount is positive, not " + amount);
        }
    }

    /** The sender by the caller, the recipient by the Handle; never the same Wallet. */
    private Parties findParties(UUID customerId, Handle recipientHandle) {
        Wallet sender =
                wallets.findByCustomer(customerId).orElseThrow(WalletNotProvisionedException::new);
        Wallet recipient =
                wallets.findByCurrentHandle(recipientHandle)
                        .orElseThrow(HandleNotFoundException::new);
        if (recipient.id().equals(sender.id())) {
            throw new SelfTransferException();
        }
        LimitTier senderTier = limitTiers.get(sender.limitTier());
        return new Parties(
                sender, senderTier, recipient, recipientTier(sender, senderTier, recipient));
    }

    /**
     * Locks the sender's Main Balance and the recipient's whole Wallet in one call, and checks they
     * all hold the Transfer's currency. Only the recipient's holding can grow, so only theirs must
     * be locked whole; the sender's can only fall.
     */
    private LockedAccounts lockAccounts(Parties parties, Money amount) {
        UUID senderAccountId = ledger.mainBalanceId(parties.sender().id());
        LockedLedgerAccounts locked =
                ledger.lockWithWholeWallet(parties.recipient().id(), List.of(senderAccountId));
        locked.requireCurrency(amount.currency());
        UUID recipientAccountId = locked.mainBalanceOf(parties.recipient().id()).id();
        return new LockedAccounts(senderAccountId, recipientAccountId, locked);
    }

    /**
     * What the checks decide on. The statuses are read after the locks, so a future freeze that
     * locks a Main Balance cannot slip between these reads and the posting; the Outflow and Inflow
     * sums after them, so they include every Transfer that committed while this one waited.
     */
    private TransferChecks.UnderLocks factsUnderLocks(
            Parties parties, LockedAccounts accounts, Money amount, Instant now) {
        Wallet sender = parties.sender();
        Wallet recipient = parties.recipient();
        return new TransferChecks.UnderLocks(
                amount,
                new TransferChecks.SenderFacts(
                        wallets.statusOf(sender.id()),
                        accounts.senderBalance(),
                        windowTotals.outflow(sender.id(), parties.senderTier(), now),
                        parties.senderTier()),
                new TransferChecks.RecipientFacts(
                        wallets.statusOf(recipient.id()),
                        windowTotals.inflow(recipient.id(), parties.recipientTier(), now),
                        accounts.locked().heldBy(recipient.id(), amount.currency()),
                        parties.recipientTier()));
    }

    /** Posts the Journal Entry, records the Completed Transfer and appends its event. */
    private Completed complete(
            Parties parties,
            LockedAccounts accounts,
            Money amount,
            @Nullable TransferNote note,
            Instant now) {
        JournalEntry entry =
                JournalEntry.move(
                        amount, accounts.senderAccountId(), accounts.recipientAccountId(), now);
        ledger.post(accounts.locked(), entry);
        Transfer transfer =
                Transfer.completed(
                        parties.sender(), parties.recipient(), amount, note, entry.id(), now);
        transfers.insert(transfer);
        spanAttributes.put(TRANSFER_ID_ATTRIBUTE, transfer.id());
        outbox.append(TransferEvents.completed(transfer, parties.sender(), parties.recipient()));
        log.info(
                "Transfer {} moved {} from Wallet {} to Wallet {}",
                transfer.id(),
                amount,
                parties.sender().id(),
                parties.recipient().id());
        return new Completed(transfer);
    }

    /** Records the Declined Transfer and appends its event; nothing moves. */
    private Declined decline(
            Parties parties,
            Money amount,
            @Nullable TransferNote note,
            TransferDecline decline,
            Instant now) {
        Transfer transfer =
                Transfer.declined(
                        parties.sender(), parties.recipient(), amount, note, decline, now);
        transfers.insert(transfer);
        spanAttributes.put(TRANSFER_ID_ATTRIBUTE, transfer.id());
        Declined declined = new Declined(transfer);
        outbox.append(TransferEvents.declined(transfer, parties.sender(), declined.decline()));
        // The precise reason, for operations; the sender is only ever told the shown one.
        log.info(
                "Transfer {} from Wallet {} to Wallet {} declined: {}",
                transfer.id(),
                parties.sender().id(),
                parties.recipient().id(),
                decline.reason());
        return declined;
    }
}
