package io.github.technoflask.flowpay.wallet.transfer.usecase;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferChecks;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferRepository;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import io.github.technoflask.flowpay.wallet.wallet.usecase.WalletNotProvisionedException;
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
 * Sends money from the caller's Main Balance to the Wallet with the recipient's Handle: sender's
 * Main Balance −, recipient's Main Balance +, in one Journal Entry.
 *
 * <p>In one transaction, after the caller's idempotency key, {@link #send} runs these steps:
 *
 * <ol>
 *   <li>{@code findParties}: the caller's Wallet and the recipient's by their current Handle;
 *       refuse sending to yourself. None of these is a Transfer: each throws, and nothing is kept;
 *   <li>(#37) Decline above the Transfer Maximum, which needs no lock;
 *   <li>{@code lockMainBalances}: both, in ascending id order (ADR-0006), so two Transfers between
 *       the same Wallets in opposite directions queue instead of deadlocking;
 *   <li>{@code factsUnderLocks}: both Wallets' statuses and the sender's balance, read under those
 *       locks, for {@link TransferChecks}: every sender-side check before any recipient-side one;
 *   <li>{@code complete} or {@code decline}: record the outcome and append its event.
 * </ol>
 *
 * A Declined Transfer is a committed outcome, returned rather than thrown, so it shows in the
 * sender's Activity and a retry replays it.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class SendTransfer {

    private final WalletRepository wallets;
    private final Ledger ledger;
    private final TransferRepository transfers;
    private final Outbox outbox;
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

    /** The two Wallets of a Transfer, found before anything is locked. */
    private record Parties(Wallet sender, Wallet recipient) {}

    /** Both Main Balances, locked and read under their locks. */
    private record LockedMainBalances(
            UUID senderAccountId, UUID recipientAccountId, LockedLedgerAccounts locked) {

        Money senderBalance() {
            return locked.get(senderAccountId).balance();
        }
    }

    /**
     * @param amount positive; the API validates it first
     * @param note the sender's note, or empty
     * @throws WalletNotProvisionedException if the caller has no Wallet
     * @throws HandleNotFoundException if no Wallet has this Handle as its current one
     * @throws SelfTransferException if the Handle is the caller's own
     * @throws IllegalArgumentException if the amount is not positive or not in the Wallets'
     *     currency
     */
    @Transactional
    public Result send(
            UUID customerId, Handle recipientHandle, Money amount, Optional<TransferNote> note) {
        requirePositive(amount);
        Parties parties = findParties(customerId, recipientHandle);
        // #37: Decline above the Transfer Maximum here, before taking any lock.

        LockedMainBalances balances = lockMainBalances(parties, amount);
        // Taken once the locks are held, so it is the instant of the decision: a Transfer that
        // waited on a lock is never dated before one that committed ahead of it (the Limit Window
        // and Activity's paging both go by it).
        Instant now = Timestamps.now(clock);

        Optional<TransferDecline> failure =
                TransferChecks.firstFailure(factsUnderLocks(parties, balances, amount));
        if (failure.isPresent()) {
            return decline(parties, amount, note, failure.get(), now);
        }
        return complete(parties, balances, amount, note, now);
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
        return new Parties(sender, recipient);
    }

    /** Locks both Main Balances in one call, and checks both hold the Transfer's currency. */
    private LockedMainBalances lockMainBalances(Parties parties, Money amount) {
        UUID senderAccountId = ledger.mainBalanceId(parties.sender().id());
        UUID recipientAccountId = ledger.mainBalanceId(parties.recipient().id());
        LockedLedgerAccounts locked = ledger.lock(List.of(senderAccountId, recipientAccountId));
        locked.requireCurrency(amount.currency());
        return new LockedMainBalances(senderAccountId, recipientAccountId, locked);
    }

    /**
     * What the checks decide on. The statuses are read after the locks, so a future freeze that
     * locks a Main Balance cannot slip between these reads and the posting.
     */
    private TransferChecks.UnderLocks factsUnderLocks(
            Parties parties, LockedMainBalances balances, Money amount) {
        return new TransferChecks.UnderLocks(
                amount,
                wallets.statusOf(parties.sender().id()),
                balances.senderBalance(),
                wallets.statusOf(parties.recipient().id()));
    }

    /** Posts the Journal Entry, records the Completed Transfer and appends its event. */
    private Completed complete(
            Parties parties,
            LockedMainBalances balances,
            Money amount,
            Optional<TransferNote> note,
            Instant now) {
        JournalEntry entry =
                JournalEntry.move(
                        amount, balances.senderAccountId(), balances.recipientAccountId(), now);
        ledger.post(balances.locked(), entry);
        Transfer transfer =
                Transfer.completed(
                        parties.sender(), parties.recipient(), amount, note, entry.id(), now);
        transfers.insert(transfer);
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
            Optional<TransferNote> note,
            TransferDecline decline,
            Instant now) {
        Transfer transfer =
                Transfer.declined(
                        parties.sender(), parties.recipient(), amount, note, decline, now);
        transfers.insert(transfer);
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
