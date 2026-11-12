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
import io.github.technoflask.flowpay.wallet.wallet.usecase.WalletNotProvisionedException;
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
 *   <li>find the caller's Wallet;
 *   <li>{@code lockAccounts}: Funding Clearing and the Main Balance, in one call (ADR-0006);
 *   <li>read the Wallet's status under those locks, and Decline unless OPEN;
 *   <li>(#37) Decline above the Balance Cap, against the locked balance;
 *   <li>{@code complete} or {@code decline}: record the outcome and append its event.
 * </ol>
 *
 * A Declined Funding is a committed outcome, returned rather than thrown.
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

    /** Funding Clearing and the Wallet's Main Balance, locked and read under their locks. */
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
        LockedAccounts accounts = lockAccounts(wallet, amount);
        // Taken once the locks are held, so it is the instant of the decision, never earlier than
        // a movement that committed ahead of it.
        Instant now = Timestamps.now(clock);

        // Read under the locks: a future freeze that locks the Main Balance cannot slip between
        // this check and the posting.
        if (!wallets.statusOf(wallet.id()).movesMoney()) {
            return decline(wallet, amount, FundingDeclineReason.WALLET_NOT_OPEN, now);
        }
        // #37: Decline above the Balance Cap here, against the locked Main Balance.
        return complete(wallet, amount, accounts, now);
    }

    private static void requirePositive(Money amount) {
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("A Funding's amount is positive, not " + amount);
        }
    }

    /** Locks both accounts in one call, and checks both hold the Funding's currency. */
    private LockedAccounts lockAccounts(Wallet wallet, Money amount) {
        UUID clearingAccountId =
                ledger.systemAccountId(LedgerAccountKind.FUNDING_CLEARING, amount.currency());
        UUID mainBalanceAccountId = ledger.mainBalanceId(wallet.id());
        LockedLedgerAccounts locked = ledger.lock(List.of(clearingAccountId, mainBalanceAccountId));
        locked.requireCurrency(amount.currency());
        return new LockedAccounts(clearingAccountId, mainBalanceAccountId, locked);
    }

    /** Posts the Journal Entry, records the Completed Funding and appends its event. */
    private Completed complete(Wallet wallet, Money amount, LockedAccounts accounts, Instant now) {
        JournalEntry entry =
                JournalEntry.move(
                        amount, accounts.clearingAccountId(), accounts.mainBalanceAccountId(), now);
        ledger.post(accounts.locked(), entry);
        Funding funding = Funding.completed(wallet.id(), amount, entry.id(), now);
        fundings.insert(funding);
        outbox.append(FundingEvents.completed(funding, wallet));
        log.info("Funding {} added {} to Wallet {}", funding.id(), amount, wallet.id());
        return new Completed(funding);
    }

    /**
     * Records the Declined Funding and appends its event; nothing moves. #37's Balance Cap will
     * pass the Limit's value here.
     */
    private Declined decline(
            Wallet wallet, Money amount, FundingDeclineReason reason, Instant now) {
        Funding funding = Funding.declined(wallet.id(), amount, reason, null, now);
        fundings.insert(funding);
        outbox.append(FundingEvents.declined(funding, wallet));
        log.info("Funding {} to Wallet {} declined: {}", funding.id(), wallet.id(), reason);
        return new Declined(funding);
    }
}
