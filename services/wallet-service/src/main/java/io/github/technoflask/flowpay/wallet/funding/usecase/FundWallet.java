package io.github.technoflask.flowpay.wallet.funding.usecase;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.persistence.LimitTierRepository;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import io.github.technoflask.flowpay.wallet.wallet.usecase.exception.WalletNotProvisionedException;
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
 * Adds money from outside FlowPay to a Customer's Wallet: Funding Clearing −, Main Balance +, in
 * one Journal Entry. It is the one way money comes in, whatever triggers it: M2's dev endpoint now,
 * the payment-service's confirmation in M3.
 *
 * <p>In one transaction, after the caller's idempotency key, {@link #fund} runs these steps:
 *
 * <ol>
 *   <li>find the caller's Wallet and its Limit Tier (changed only by migration, so read unlocked);
 *   <li>{@code lockAccounts}: Funding Clearing and the whole Wallet, in one call (ADR-0006), so
 *       what the Wallet holds cannot change under the Balance Cap check;
 *   <li>read the Wallet's status under those locks, and Decline unless OPEN;
 *   <li>Decline if what the Wallet holds plus the amount would go over its Balance Cap;
 *   <li>{@code complete} or {@code decline}: record the outcome and append its event.
 * </ol>
 *
 * Funding does not count towards the Inflow Limit, which is about money received in Transfers; the
 * Balance Cap is what bounds it.
 *
 * <p>A Declined Funding is a committed outcome, returned rather than thrown.
 *
 * <p>Every Funding locks the one Funding Clearing account per currency, so Fundings queue on it
 * (each holds it for a few milliseconds). Accepted for M2; lifting it would mean sharding Funding
 * Clearing.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class FundWallet {

    private final WalletRepository wallets;
    private final LimitTierRepository limitTiers;
    private final Ledger ledger;
    private final FundingRepository fundings;
    private final Outbox outbox;
    private final Clock clock;

    public sealed interface Result {
        Funding funding();
    }

    /** The money is in the Main Balance. */
    public record Completed(Funding funding) implements Result {}

    /** Nothing moved; the Funding is recorded with its reason. */
    public record Declined(Funding funding) implements Result {}

    /**
     * Funding Clearing and all the Wallet's Customer Ledger Accounts, locked and read under them.
     */
    private record LockedAccounts(
            UUID clearingAccountId, UUID mainBalanceAccountId, LockedLedgerAccounts locked) {}

    /**
     * @param amount positive, in the Wallet's currency
     * @throws WalletNotProvisionedException if the Customer has no Wallet; nothing is written
     * @throws IllegalArgumentException if the amount is not positive or not in the Wallet's
     *     currency (the API validates both first)
     */
    @Transactional
    public Result fund(UUID customerId, Money amount) {
        requirePositive(amount);
        Wallet wallet =
                wallets.findByCustomer(customerId).orElseThrow(WalletNotProvisionedException::new);
        Money balanceCap = limitTiers.get(wallet.limitTier()).balanceCap();
        LockedAccounts accounts = lockAccounts(wallet, amount);
        // Taken once the locks are held, so it is the instant of the decision, never earlier than
        // a movement that committed ahead of it.
        Instant now = Timestamps.now(clock);

        // Read under the locks: a future freeze that locks the Main Balance cannot slip between
        // this check and the posting.
        if (!wallets.statusOf(wallet.id()).movesMoney()) {
            return decline(wallet, amount, FundingDeclineReason.WALLET_NOT_OPEN, now);
        }
        Money held = accounts.locked().heldBy(wallet.id(), amount.currency());
        if (LimitTier.wouldExceed(held, amount, balanceCap)) {
            return declineAtLimit(
                    wallet,
                    amount,
                    FundingDeclineReason.WALLET_BALANCE_CAP_EXCEEDED,
                    balanceCap,
                    now);
        }
        return complete(wallet, amount, accounts, now);
    }

    private static void requirePositive(Money amount) {
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("A Funding's amount is positive, not " + amount);
        }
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

    /** Posts the Journal Entry, records the Completed Funding and appends its event. */
    private Completed complete(Wallet wallet, Money amount, LockedAccounts accounts, Instant now) {
        JournalEntry entry =
                JournalEntry.move(
                        amount, accounts.clearingAccountId(), accounts.mainBalanceAccountId(), now);
        ledger.post(accounts.locked(), entry);
        // Interim until #50 step 4, which completes the top-up's PENDING Funding instead.
        Funding funding =
                Funding.pending(UuidV7.generate(), wallet.id(), amount, now)
                        .complete(entry.id(), now);
        fundings.insert(funding);
        outbox.append(FundingEvents.completed(funding, wallet));
        log.info("Funding {} added {} to Wallet {}", funding.id(), amount, wallet.id());
        return new Completed(funding);
    }

    /** Declines for a reason that is not a Limit, so no Limit value is recorded. */
    private Declined decline(
            Wallet wallet, Money amount, FundingDeclineReason reason, Instant now) {
        return record(
                wallet,
                Funding.declinedAtOpening(
                        UuidV7.generate(), wallet.id(), amount, reason, null, now));
    }

    /** Declines by a Limit, recording the Limit's value at the time. */
    private Declined declineAtLimit(
            Wallet wallet,
            Money amount,
            FundingDeclineReason reason,
            Money limitValue,
            Instant now) {
        return record(
                wallet,
                Funding.declinedAtOpening(
                        UuidV7.generate(), wallet.id(), amount, reason, limitValue, now));
    }

    /** Records the Declined Funding and appends its event; nothing moves. */
    private Declined record(Wallet wallet, Funding funding) {
        FundingDeclineReason reason = funding.declineReason();
        fundings.insert(funding);
        outbox.append(FundingEvents.declined(funding, wallet));
        log.info("Funding {} to Wallet {} declined: {}", funding.id(), wallet.id(), reason);
        return new Declined(funding);
    }
}
