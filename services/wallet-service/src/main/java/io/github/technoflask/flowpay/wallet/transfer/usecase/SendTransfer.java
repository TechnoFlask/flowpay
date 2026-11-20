package io.github.technoflask.flowpay.wallet.transfer.usecase;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.platform.tracing.SpanAttributes;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.limit.domain.BalanceCapReservations;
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
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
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
 * <p>{@link #send} runs these steps in one transaction, after the caller's idempotency key; each is
 * the method of the same name, below it in this order:
 *
 * <ol>
 *   <li>{@code findParties}: who sends and who receives. A problem here is not a Transfer: it
 *       throws, and nothing is kept;
 *   <li>{@code checkBeforeLocking}: the one check that needs no lock;
 *   <li>{@code lock}: the Ledger Accounts the Transfer reads and moves, so nothing else changes
 *       them until it commits;
 *   <li>{@code checkUnderLocks}: every other check, on facts read under those locks;
 *   <li>{@code decline} or {@code complete}: record the outcome and append its event.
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
    private final BalanceCapReservations reservations;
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

        Optional<TransferDecline> tooLarge = checkBeforeLocking(parties, amount);
        if (tooLarge.isPresent()) {
            return decline(parties, amount, note, tooLarge.get(), Timestamps.now(clock));
        }

        LockedAccounts accounts = lock(parties, amount);
        Instant now = Timestamps.now(clock);

        Optional<TransferDecline> failure = checkUnderLocks(parties, accounts, amount, now);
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

    // ---- 1. Who sends and who receives ----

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
        LimitTier recipientTier = recipientTier(sender, senderTier, recipient);
        return new Parties(sender, senderTier, recipient, recipientTier);
    }

    /** One read when both Wallets share a tier, as every Wallet does in M2. */
    private LimitTier recipientTier(Wallet sender, LimitTier senderTier, Wallet recipient) {
        return recipient.limitTier().equals(sender.limitTier())
                ? senderTier
                : limitTiers.get(recipient.limitTier());
    }

    // ---- 2. The check that needs no lock ----

    /**
     * Declines above the sender's Transfer Maximum, which depends only on the amount and the tier.
     *
     * <p>No lock is taken on this path, so its instant is not ordered against the sender's locked
     * Transfers. It never counts towards a Limit (it is Declined); only the sender's own Activity
     * could list it a moment out of commit order.
     */
    private static Optional<TransferDecline> checkBeforeLocking(Parties parties, Money amount) {
        return TransferChecks.beforeLocks(amount, parties.senderTier());
    }

    // ---- 3. Lock ----

    /**
     * Locks the sender's Main Balance and every one of the recipient's Customer Ledger Accounts, in
     * one call, in ascending id order (ADR-0006), so two Transfers between the same Wallets in
     * opposite directions queue instead of deadlocking. Checks they all hold the Transfer's
     * currency.
     *
     * <p>Both Main Balance ids are read before the locks: a Ledger Account's id never changes and
     * the account is never deleted, so they cannot go stale. The recipient's is among the accounts
     * locked with their whole Wallet.
     *
     * <p>All of the recipient's accounts, so what they hold, which the Balance Cap is checked
     * against, cannot change. Only the recipient's holding can grow; the sender's can only fall, so
     * their Main Balance alone is enough.
     *
     * <p>{@link #send} reads the clock once this returns, so the instant is that of the decision: a
     * Transfer that waited on a lock is never dated before one that committed ahead of it (the
     * Limit Window and Activity's paging both go by it).
     */
    private LockedAccounts lock(Parties parties, Money amount) {
        UUID senderAccountId = ledger.mainBalanceId(parties.sender().id());
        UUID recipientAccountId = ledger.mainBalanceId(parties.recipient().id());
        LockedLedgerAccounts locked =
                ledger.lockWithWholeWallet(parties.recipient().id(), List.of(senderAccountId));
        locked.requireCurrency(amount.currency());
        return new LockedAccounts(senderAccountId, recipientAccountId, locked);
    }

    // ---- 4. The checks under the locks ----

    /**
     * Every sender-side check before any recipient-side one, on facts read under the locks. The
     * statuses are read after the locks, so a future freeze that locks a Main Balance cannot slip
     * between these reads and the posting; the Outflow and Inflow sums after them, so they include
     * every Transfer that committed while this one waited.
     */
    private Optional<TransferDecline> checkUnderLocks(
            Parties parties, LockedAccounts accounts, Money amount, Instant now) {
        TransferChecks.SenderFacts sender = senderFacts(parties, accounts, now);
        TransferChecks.RecipientFacts recipient = recipientFacts(parties, accounts, amount, now);
        TransferChecks.UnderLocks facts = new TransferChecks.UnderLocks(amount, sender, recipient);
        return TransferChecks.firstFailure(facts);
    }

    private TransferChecks.SenderFacts senderFacts(
            Parties parties, LockedAccounts accounts, Instant now) {
        UUID walletId = parties.sender().id();
        LimitTier tier = parties.senderTier();
        WalletStatus status = wallets.statusOf(walletId);
        Money mainBalance = accounts.senderBalance();
        Money outflowUsed = windowTotals.outflow(walletId, tier, now);
        return new TransferChecks.SenderFacts(status, mainBalance, outflowUsed, tier);
    }

    private TransferChecks.RecipientFacts recipientFacts(
            Parties parties, LockedAccounts accounts, Money amount, Instant now) {
        UUID walletId = parties.recipient().id();
        LimitTier tier = parties.recipientTier();
        WalletStatus status = wallets.statusOf(walletId);
        Money inflowUsed = windowTotals.inflow(walletId, tier, now);
        Money held = accounts.locked().heldBy(walletId, amount.currency());
        Money reserved = reservations.reservedFor(walletId, amount.currency());
        return new TransferChecks.RecipientFacts(status, inflowUsed, held, reserved, tier);
    }

    // ---- 5. Record the outcome ----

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

    // ---- What the steps pass along ----

    /**
     * The two Wallets of a Transfer and their Limit Tiers, found before anything is locked. A tier
     * changes only by migration, so reading it unlocked is safe.
     *
     * <p>The Wallets' statuses here were read before the locks: never decide on them. {@code
     * checkUnderLocks} reads the statuses it decides on again, under the locks.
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
}
