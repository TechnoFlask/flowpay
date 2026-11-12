package io.github.technoflask.flowpay.wallet.transfer.usecase;

import io.github.technoflask.flowpay.contracts.wallet.TransferCompleted;
import io.github.technoflask.flowpay.contracts.wallet.TransferDeclined;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccount;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferChecks;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferRepository;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 * <p>In one transaction, after the caller's idempotency key:
 *
 * <ol>
 *   <li>find the caller's Wallet and the recipient's by their current Handle; refuse sending to
 *       yourself. None of these is a Transfer: each throws, and nothing is kept;
 *   <li>(#37) Decline above the Transfer Maximum, which needs no lock;
 *   <li>lock both Main Balances, in ascending id order (ADR-0006), so two Transfers between the
 *       same Wallets in opposite directions queue instead of deadlocking;
 *   <li>read both Wallets' statuses under those locks, and run {@link TransferChecks} against the
 *       locked balances: every sender-side check before any recipient-side one;
 *   <li>post the Journal Entry and record the Transfer, or record the Declined one; append its
 *       event.
 * </ol>
 *
 * A Declined Transfer is a committed outcome, returned rather than thrown, so it shows in the
 * sender's Activity and a retry replays it.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class SendTransfer {

    /** Transfer events go on {@code flowpay.wallet.transfer}, keyed by the Transfer. */
    static final String AGGREGATE_TYPE = "transfer";

    private final WalletRepository wallets;
    private final Ledger ledger;
    private final TransferRepository transfers;
    private final Outbox outbox;
    private final Clock clock;

    public sealed interface Result {
        Transfer transfer();
    }

    /**
     * The money is in the recipient's Main Balance.
     *
     * @param recipientHandle the Handle it was sent to, the recipient's current one
     */
    public record Completed(Transfer transfer, Handle recipientHandle) implements Result {}

    /**
     * Nothing moved; the Transfer is recorded with its reason.
     *
     * @param decline what the sender may be told
     */
    public record Declined(Transfer transfer, Handle recipientHandle, SenderDecline decline)
            implements Result {}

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
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("A Transfer's amount is positive, not " + amount);
        }
        Wallet sender =
                wallets.findByCustomer(customerId).orElseThrow(WalletNotProvisionedException::new);
        Wallet recipient =
                wallets.findByCurrentHandle(recipientHandle)
                        .orElseThrow(HandleNotFoundException::new);
        if (recipient.id().equals(sender.id())) {
            throw new SelfTransferException();
        }
        // #37: Decline above the Transfer Maximum here, before taking any lock.

        UUID senderMain = mainBalanceId(sender);
        UUID recipientMain = mainBalanceId(recipient);
        LockedLedgerAccounts locked = ledger.lock(List.of(senderMain, recipientMain));
        LedgerAccount senderAccount = locked.get(senderMain);
        if (senderAccount.currency() != amount.currency()
                || locked.get(recipientMain).currency() != amount.currency()) {
            throw new IllegalArgumentException(
                    "Both Wallets must hold " + amount.currency() + " for this Transfer");
        }
        // Taken once the locks are held, so it is the instant of the decision: a Transfer that
        // waited
        // on a lock is never dated before one that committed ahead of it (the Limit Window and
        // Activity's paging both go by it). Postgres keeps microseconds: truncated, the returned
        // Transfer equals the row.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);

        // Read under the locks: a future freeze that locks a Main Balance cannot slip between
        // these reads and the posting.
        TransferChecks.UnderLocks facts =
                new TransferChecks.UnderLocks(
                        amount, status(sender), senderAccount.balance(), status(recipient));
        TransferNote theNote = note.orElse(null);
        Optional<TransferChecks.Decline> failure = TransferChecks.firstFailure(facts);
        if (failure.isPresent()) {
            return decline(sender, recipient, amount, theNote, failure.get(), now);
        }

        JournalEntry entry = JournalEntry.move(amount, senderMain, recipientMain, now);
        ledger.post(locked, entry);
        Transfer transfer =
                Transfer.completed(sender.id(), recipient.id(), amount, theNote, entry.id(), now);
        transfers.insert(transfer);
        outbox.append(
                new OutboxEvent(
                        AGGREGATE_TYPE,
                        transfer.id(),
                        TransferCompleted.TYPE,
                        TransferCompleted.VERSION,
                        new TransferCompleted(
                                transfer.id(),
                                sender.id(),
                                sender.customerId(),
                                sender.handle().value(),
                                recipient.id(),
                                recipient.customerId(),
                                recipient.handle().value(),
                                amount.toPlainString(),
                                amount.currency().name(),
                                theNote == null ? null : theNote.value())));
        log.info(
                "Transfer {} moved {} from Wallet {} to Wallet {}",
                transfer.id(),
                amount,
                sender.id(),
                recipient.id());
        return new Completed(transfer, recipient.handle());
    }

    private Declined decline(
            Wallet sender,
            Wallet recipient,
            Money amount,
            TransferNote note,
            TransferChecks.Decline decline,
            Instant now) {
        Transfer transfer =
                Transfer.declined(sender.id(), recipient.id(), amount, note, decline, now);
        transfers.insert(transfer);
        SenderDecline shown = transfer.senderDecline().orElseThrow();
        outbox.append(
                new OutboxEvent(
                        AGGREGATE_TYPE,
                        transfer.id(),
                        TransferDeclined.TYPE,
                        TransferDeclined.VERSION,
                        new TransferDeclined(
                                transfer.id(),
                                sender.id(),
                                sender.customerId(),
                                recipient.handle().value(),
                                amount.toPlainString(),
                                amount.currency().name(),
                                shown.reason().name())));
        // The precise reason, for operations; the sender is only ever told the shown one.
        log.info(
                "Transfer {} from Wallet {} to Wallet {} declined: {}",
                transfer.id(),
                sender.id(),
                recipient.id(),
                decline.reason());
        return new Declined(transfer, recipient.handle(), shown);
    }

    private UUID mainBalanceId(Wallet wallet) {
        return ledger.mainBalanceId(wallet.id())
                .orElseThrow(
                        () ->
                                new IllegalStateException(
                                        "Wallet " + wallet.id() + " has no Main Balance"));
    }

    private WalletStatus status(Wallet wallet) {
        return wallets.findStatus(wallet.id())
                .orElseThrow(() -> new IllegalStateException("Wallet " + wallet.id()));
    }
}
