package io.github.technoflask.flowpay.wallet.funding.usecase;

import io.github.technoflask.flowpay.contracts.wallet.FundingCompleted;
import io.github.technoflask.flowpay.contracts.wallet.FundingDeclined;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.outbox.OutboxEvent;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccount;
import io.github.technoflask.flowpay.wallet.ledger.domain.LedgerAccountKind;
import io.github.technoflask.flowpay.wallet.ledger.domain.LockedLedgerAccounts;
import io.github.technoflask.flowpay.wallet.ledger.usecase.Ledger;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.persistence.WalletRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Adds money from outside FlowPay to a Customer's Wallet: Funding Clearing −, Main Balance +, in
 * one Journal Entry (S-11.3). It is the one way money comes in, whatever triggers it: M2's dev
 * endpoint now, the payment-service's confirmation in M3.
 *
 * <p>In one transaction, after the caller's idempotency key (S-11.10):
 *
 * <ol>
 *   <li>find the Wallet and its two Ledger Accounts;
 *   <li>lock both accounts (ADR-0006);
 *   <li>read the Wallet's status under those locks, and Decline unless OPEN (S-11.6);
 *   <li>(#37) Decline above the Balance Cap, against the locked balances;
 *   <li>post the Journal Entry, record the Funding, append its event.
 * </ol>
 *
 * A Declined Funding is a committed outcome, returned rather than thrown (S-11.12).
 *
 * <p>Every Funding locks the one Funding Clearing account per currency, so Fundings queue on it
 * (each holds it for a few milliseconds). Accepted for M2; see the decision log on its limits.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class FundWallet {

    /** Funding events go on the Wallet's topic, keyed by the Wallet, so they stay in order. */
    static final String AGGREGATE_TYPE = "wallet";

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

    /**
     * @param amount positive, in the Wallet's currency
     * @throws WalletNotFoundException if the Customer has no Wallet; nothing is written
     * @throws IllegalArgumentException if the amount is not positive or not in the Wallet's
     *     currency (the API validates both first)
     */
    @Transactional
    public Result fund(UUID customerId, Money amount) {
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("A Funding's amount is positive, not " + amount);
        }
        Wallet wallet =
                wallets.findByCustomer(customerId).orElseThrow(WalletNotFoundException::new);

        UUID mainBalanceId =
                ledger.mainBalanceId(wallet.id())
                        .orElseThrow(
                                () ->
                                        new IllegalStateException(
                                                "Wallet " + wallet.id() + " has no Main Balance"));
        UUID clearingId =
                ledger.systemAccountId(LedgerAccountKind.FUNDING_CLEARING, amount.currency());
        LockedLedgerAccounts locked = ledger.lock(List.of(clearingId, mainBalanceId));
        // Taken once the locks are held, so it is the instant of the decision, never earlier than
        // a movement that committed ahead of it. Postgres keeps microseconds: truncated, the
        // returned Funding equals the row.
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        LedgerAccount mainBalance = locked.get(mainBalanceId);
        if (mainBalance.currency() != amount.currency()) {
            throw new IllegalArgumentException(
                    "Wallet "
                            + wallet.id()
                            + " holds "
                            + mainBalance.currency()
                            + ", not "
                            + amount.currency());
        }

        // Read under the locks: a future freeze that locks the Main Balance cannot slip between
        // this check and the posting.
        WalletStatus status =
                wallets.findStatus(wallet.id())
                        .orElseThrow(() -> new IllegalStateException("Wallet " + wallet.id()));
        if (!status.movesMoney()) {
            return decline(wallet, amount, FundingDeclineReason.WALLET_NOT_OPEN, null, now);
        }

        JournalEntry entry = JournalEntry.move(amount, clearingId, mainBalanceId, now);
        ledger.post(locked, entry);
        Funding funding = Funding.completed(wallet.id(), amount, entry.id(), now);
        fundings.insert(funding);
        outbox.append(
                new OutboxEvent(
                        AGGREGATE_TYPE,
                        wallet.id(),
                        FundingCompleted.TYPE,
                        FundingCompleted.VERSION,
                        new FundingCompleted(
                                funding.id(),
                                wallet.id(),
                                wallet.customerId(),
                                amount.toPlainString(),
                                amount.currency().name())));
        log.info("Funding {} added {} to Wallet {}", funding.id(), amount, wallet.id());
        return new Completed(funding);
    }

    private Declined decline(
            Wallet wallet,
            Money amount,
            FundingDeclineReason reason,
            Money limitValue,
            Instant now) {
        Funding funding = Funding.declined(wallet.id(), amount, reason, limitValue, now);
        fundings.insert(funding);
        outbox.append(
                new OutboxEvent(
                        AGGREGATE_TYPE,
                        wallet.id(),
                        FundingDeclined.TYPE,
                        FundingDeclined.VERSION,
                        new FundingDeclined(
                                funding.id(),
                                wallet.id(),
                                wallet.customerId(),
                                amount.toPlainString(),
                                amount.currency().name(),
                                reason.name())));
        log.info("Funding {} to Wallet {} declined: {}", funding.id(), wallet.id(), reason);
        return new Declined(funding);
    }
}
