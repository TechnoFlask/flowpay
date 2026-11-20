package io.github.technoflask.flowpay.wallet.funding.usecase;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Settles a Pending Funding once its card is charged: moves the money in (Funding Clearing −, Main
 * Balance +, in one Journal Entry) and marks it Completed, or marks it Declined if the Wallet can
 * no longer take money. It is the one way money comes into a Wallet.
 *
 * <p>In one transaction, {@link #fund} runs these steps (S-18.4):
 *
 * <ol>
 *   <li>lock the Funding row by its top-up id. A Cancel Funding waits behind it, so a Funding is
 *       never posted and then found Cancelled; a concurrent retry waits, then finds it settled;
 *   <li>if it is no longer Pending, return its stored outcome: a retry, or a Funding cancelled
 *       first. Nothing is written;
 *   <li>lock Funding Clearing and the whole Wallet;
 *   <li>re-read the Wallet's status under those locks, and Decline unless OPEN: a freeze or close
 *       is a new fact since admission;
 *   <li>otherwise post the Journal Entry and mark the Funding Completed;
 *   <li>append the outcome's event.
 * </ol>
 *
 * <p>No Limit is checked again: Open Funding decided them at admission and reserved the headroom,
 * and everything since respected the reservation. Re-checking would only decline money that was
 * within the rules, after the card was charged.
 *
 * <p>A Decline here means the card was charged; the workflow refunds it. Wallet never refunds
 * (S-18.4).
 *
 * <p>Lock order is the Funding row, then Ledger Accounts, everywhere, so this never deadlocks with
 * Cancel Funding or Open Funding. Every completion locks the one Funding Clearing account per
 * currency, so completions queue on it for a few milliseconds each; lifting that would mean
 * sharding Funding Clearing.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class FundWallet {

    private final FundingRepository fundings;
    private final WalletRepository wallets;
    private final Ledger ledger;
    private final Outbox outbox;
    private final Clock clock;

    public sealed interface Result {
        Funding funding();
    }

    /** The money is in the Main Balance. */
    public record Completed(Funding funding) implements Result {}

    /** Nothing moved; the Funding is Declined with its reason. */
    public record Declined(Funding funding) implements Result {}

    /** Nothing moved; the Funding was Cancelled before it could be settled. */
    public record Cancelled(Funding funding) implements Result {}

    /**
     * Funding Clearing and all the Wallet's Customer Ledger Accounts, locked and read under them.
     */
    private record LockedAccounts(
            UUID clearingAccountId, UUID mainBalanceAccountId, LockedLedgerAccounts locked) {}

    /**
     * @param topUpId the top-up id Open Funding admitted, which is the Funding's id
     * @throws FundingNotFoundException if no Funding has this id; nothing is written
     */
    @Transactional
    public Result fund(UUID topUpId) {
        Funding funding =
                fundings.lock(topUpId).orElseThrow(() -> new FundingNotFoundException(topUpId));
        if (!funding.isPending()) {
            log.info("Funding {} is already {}; returning it", topUpId, funding.status());
            return outcome(funding);
        }
        Wallet wallet =
                wallets.find(funding.walletId())
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Funding " + topUpId + " has no Wallet"));
        LockedAccounts accounts = lockAccounts(wallet, funding.amount());
        // Taken once the locks are held, so it is the instant of the decision, never earlier than
        // a movement that committed ahead of it.
        Instant now = Timestamps.now(clock);

        // Read under the locks: a freeze that locks the Main Balance cannot slip between this check
        // and the posting.
        if (!wallets.statusOf(wallet.id()).movesMoney()) {
            return decline(funding, wallet, now);
        }
        return complete(funding, wallet, accounts, now);
    }

    /** A settled Funding's stored outcome, for a retry or a Funding cancelled first. */
    private static Result outcome(Funding funding) {
        return switch (funding.status()) {
            case COMPLETED -> new Completed(funding);
            case DECLINED -> new Declined(funding);
            case CANCELLED -> new Cancelled(funding);
            case PENDING ->
                    throw new IllegalStateException("Funding " + funding.id() + " is Pending");
        };
    }

    /**
     * Locks Funding Clearing and the whole Wallet in one call, and checks they all hold the
     * Funding's currency.
     */
    private LockedAccounts lockAccounts(Wallet wallet, Money amount) {
        UUID clearingAccountId =
                ledger.systemAccountId(LedgerAccountKind.FUNDING_CLEARING, amount.currency());
        LockedLedgerAccounts locked =
                ledger.lockWithWholeWallet(wallet.id(), List.of(clearingAccountId));
        locked.requireCurrency(amount.currency());
        UUID mainBalanceAccountId = locked.mainBalanceOf(wallet.id()).id();
        return new LockedAccounts(clearingAccountId, mainBalanceAccountId, locked);
    }

    /** Posts the Journal Entry, marks the Funding Completed and appends its event. */
    private Completed complete(
            Funding pending, Wallet wallet, LockedAccounts accounts, Instant now) {
        JournalEntry entry =
                JournalEntry.move(
                        pending.amount(),
                        accounts.clearingAccountId(),
                        accounts.mainBalanceAccountId(),
                        now);
        ledger.post(accounts.locked(), entry);
        Funding completed = pending.complete(entry.id(), now);
        settle(completed);
        outbox.append(FundingEvents.completed(completed, wallet));
        log.info(
                "Funding {} added {} to Wallet {}",
                completed.id(),
                completed.amount(),
                wallet.id());
        return new Completed(completed);
    }

    /** Marks the Funding Declined (the Wallet is not open) and appends its event; nothing moves. */
    private Declined decline(Funding pending, Wallet wallet, Instant now) {
        Funding declined = pending.decline(FundingDeclineReason.WALLET_NOT_OPEN, null, now);
        settle(declined);
        outbox.append(FundingEvents.declined(declined, wallet));
        log.info(
                "Funding {} to Wallet {} declined: the Wallet is not open",
                declined.id(),
                wallet.id());
        return new Declined(declined);
    }

    /** Under the row lock taken first, the Funding is still Pending, so the update must apply. */
    private void settle(Funding settled) {
        if (!fundings.settle(settled)) {
            throw new IllegalStateException(
                    "Funding " + settled.id() + " left Pending under its own row lock");
        }
    }
}
