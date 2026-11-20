package io.github.technoflask.flowpay.wallet.funding.usecase;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.outbox.Outbox;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingDeclineReason;
import io.github.technoflask.flowpay.wallet.funding.domain.FundingStatus;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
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
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Admits a top-up into a Wallet before its card is charged: either a PENDING Funding, keyed by the
 * top-up id, that reserves Funding Limit and Balance Cap headroom until it settles, or a Declined
 * Funding with the reason. Nothing moves in the ledger; {@link FundWallet} moves the money later.
 *
 * <p>In one transaction, {@link #open} runs these steps (S-18.1 to S-18.3, S-18.5):
 *
 * <ol>
 *   <li>find the Customer's Wallet and its Limit Tier (changed only by migration, so read
 *       unlocked);
 *   <li>lock all the Wallet's Customer Ledger Accounts ({@code lockWithWholeWallet}). The lock
 *       makes the sums below safe: every Open Funding, FundWallet and incoming Transfer of this
 *       Wallet takes it, so two Open Fundings queue instead of each seeing room for itself;
 *   <li>look for a Funding already keyed by this top-up id. Found: a retry, so return its outcome
 *       unchanged. Read under the lock, so a concurrent first run has committed by now;
 *   <li>Decline unless the Wallet is OPEN;
 *   <li>Decline above the Funding Maximum;
 *   <li>Decline if the Pending and Completed Fundings in the Limit Window, plus this one, would
 *       pass the Funding Limit;
 *   <li>Decline if what the Wallet holds, plus its Pending Fundings, plus this one, would pass the
 *       Balance Cap;
 *   <li>otherwise insert the PENDING Funding.
 * </ol>
 *
 * <p>A Decline is stored, so a retry gets the same answer instead of re-running the checks and
 * maybe passing (S-18.5), and its event is appended. Opening appends no event: no money moved.
 *
 * <p>No Funding Clearing lock: nothing is posted, so Open Fundings of different Wallets never wait
 * for each other.
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
@Slf4j
public class OpenFunding {

    private final WalletRepository wallets;
    private final LimitTierRepository limitTiers;
    private final Ledger ledger;
    private final FundingRepository fundings;
    private final Outbox outbox;
    private final Clock clock;

    public sealed interface Result {
        Funding funding();
    }

    /** A Funding exists for the top-up and was admitted; the card may be charged. */
    public record Opened(Funding funding) implements Result {}

    /** The top-up was refused; its Funding is stored Declined with the reason. */
    public record Declined(Funding funding) implements Result {}

    /**
     * @param topUpId payment-service's top-up id, which becomes the Funding's id
     * @param amount positive, in the Wallet's currency
     * @throws WalletNotProvisionedException if the Customer has no Wallet; nothing is written
     * @throws FundingMismatchException if the top-up id already keys a Funding for another Wallet
     *     or amount; nothing is written
     * @throws IllegalArgumentException if the amount is not positive or not in the Wallet's
     *     currency
     */
    @Transactional
    public Result open(UUID topUpId, UUID customerId, Money amount) {
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("A Funding's amount is positive, not " + amount);
        }
        Wallet wallet =
                wallets.findByCustomer(customerId).orElseThrow(WalletNotProvisionedException::new);
        LimitTier tier = limitTiers.get(wallet.limitTier());
        if (amount.currency() != tier.currency()) {
            throw new IllegalArgumentException(
                    "The Wallet holds " + tier.currency() + ", not " + amount.currency());
        }
        LockedLedgerAccounts locked = ledger.lockWithWholeWallet(wallet.id(), List.of());

        Optional<Funding> earlier = fundings.find(topUpId);
        if (earlier.isPresent()) {
            return replay(earlier.get(), wallet, amount);
        }
        // Taken once the lock is held, so it is the instant of the decision.
        Instant now = Timestamps.now(clock);

        if (!wallets.statusOf(wallet.id()).movesMoney()) {
            return decline(
                    topUpId, wallet, amount, FundingDeclineReason.WALLET_NOT_OPEN, null, now);
        }
        Money nothing = Money.zero(amount.currency());
        if (LimitTier.wouldExceed(nothing, amount, tier.fundingMaximum())) {
            return decline(
                    topUpId,
                    wallet,
                    amount,
                    FundingDeclineReason.WALLET_FUNDING_MAXIMUM_EXCEEDED,
                    tier.fundingMaximum(),
                    now);
        }
        Money inWindow =
                fundings.pendingOrCompletedSince(
                        wallet.id(), tier.windowStart(now), amount.currency());
        if (LimitTier.wouldExceed(inWindow, amount, tier.fundingLimit())) {
            return decline(
                    topUpId,
                    wallet,
                    amount,
                    FundingDeclineReason.WALLET_FUNDING_LIMIT_EXCEEDED,
                    tier.fundingLimit(),
                    now);
        }
        Money promised =
                locked.heldBy(wallet.id(), amount.currency())
                        .plus(fundings.pendingTotal(wallet.id(), amount.currency()));
        if (LimitTier.wouldExceed(promised, amount, tier.balanceCap())) {
            return decline(
                    topUpId,
                    wallet,
                    amount,
                    FundingDeclineReason.WALLET_BALANCE_CAP_EXCEEDED,
                    tier.balanceCap(),
                    now);
        }

        Funding pending = Funding.pending(topUpId, wallet.id(), amount, now);
        fundings.insert(pending);
        log.info("Funding {} opened for {} to Wallet {}", topUpId, amount, wallet.id());
        return new Opened(pending);
    }

    /**
     * A retry's answer: the first run's outcome. A Funding declined at opening stays Declined; one
     * that was opened answers Opened whatever happened to it since, because that is what opening it
     * answered. (A Funding declined later, by FundWallet, would also answer Declined here, but the
     * workflow never re-runs Open Funding after FundWallet.)
     */
    private Result replay(Funding earlier, Wallet wallet, Money amount) {
        if (!earlier.walletId().equals(wallet.id()) || earlier.amount().compareTo(amount) != 0) {
            throw new FundingMismatchException(earlier.id());
        }
        log.info("Funding {} already exists ({}); returning it", earlier.id(), earlier.status());
        return earlier.status() == FundingStatus.DECLINED
                ? new Declined(earlier)
                : new Opened(earlier);
    }

    private Declined decline(
            UUID topUpId,
            Wallet wallet,
            Money amount,
            FundingDeclineReason reason,
            @Nullable Money limitValue,
            Instant now) {
        Funding declined =
                Funding.declinedAtOpening(topUpId, wallet.id(), amount, reason, limitValue, now);
        fundings.insert(declined);
        outbox.append(FundingEvents.declined(declined, wallet));
        log.info("Funding {} to Wallet {} declined at opening: {}", topUpId, wallet.id(), reason);
        return new Declined(declined);
    }
}
