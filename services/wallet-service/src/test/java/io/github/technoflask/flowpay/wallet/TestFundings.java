package io.github.technoflask.flowpay.wallet;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.persistence.FundingRepository;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundWallet;
import io.github.technoflask.flowpay.wallet.funding.usecase.OpenFunding;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.limit.persistence.LimitTierRepository;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.time.Clock;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Money into test Wallets the one way it comes in: Open Funding, then FundWallet, as the top-up
 * workflow will. Committed, like everything a Wallet test sets up.
 */
@Component
@RequiredArgsConstructor
public class TestFundings {

    /** Past the Limit Window, so an aged Funding no longer counts towards the Funding Limit. */
    private static final Duration PAST_THE_WINDOW = Duration.ofHours(1);

    private final ProvisionWallet provision;
    private final TransactionTemplate tx;
    private final OpenFunding openFunding;
    private final FundWallet fundWallet;
    private final FundingRepository fundings;
    private final LimitTierRepository limitTiers;
    private final Clock clock;

    /** A new Wallet funded with this amount (see {@link #fund}). */
    public Wallet funded(String amount) {
        Wallet wallet = TestWallets.provision(provision, tx);
        fund(wallet, amount);
        return wallet;
    }

    /**
     * Funds the Wallet with this amount, however large: in top-ups of at most its Funding Maximum,
     * and, whenever the next one would pass its Funding Limit, after moving its earlier Fundings
     * out of the Limit Window ({@link TestWallets#ageFundings}). A small amount is one top-up, aged
     * nothing. Only the Balance Cap still applies.
     */
    public void fund(Wallet wallet, String amount) {
        LimitTier tier = limitTiers.get(wallet.limitTier());
        Money left = TestMoney.inr(amount);
        while (left.isPositive()) {
            Money next = min(left, tier.fundingMaximum());
            Money inWindow =
                    fundings.pendingOrCompletedSince(
                            wallet.id(), tier.windowStart(Timestamps.now(clock)), next.currency());
            if (LimitTier.wouldExceed(inWindow, next, tier.fundingLimit())) {
                TestWallets.ageFundings(wallet.id(), tier.limitWindow().plus(PAST_THE_WINDOW));
            }
            topUp(wallet, next);
            left = left.minus(next);
        }
    }

    /** One top-up of this amount, opened and completed; returns the Completed Funding. */
    public Funding topUp(Wallet wallet, String amount) {
        return topUp(wallet, TestMoney.inr(amount));
    }

    /** One top-up, opened and left Pending: a reservation that has not arrived. */
    public Funding open(Wallet wallet, String amount) {
        OpenFunding.Result opened = attemptOpen(wallet, amount);
        if (!(opened instanceof OpenFunding.Opened)) {
            throw new IllegalStateException("Opening the test Funding was declined: " + opened);
        }
        return opened.funding();
    }

    /** One top-up that Open Funding must decline; returns the Declined Funding it stored. */
    public Funding declined(Wallet wallet, String amount) {
        OpenFunding.Result result = attemptOpen(wallet, amount);
        if (!(result instanceof OpenFunding.Declined)) {
            throw new IllegalStateException("The test Funding was not declined: " + result);
        }
        return result.funding();
    }

    /** One top-up, whatever Open Funding answers. */
    public OpenFunding.Result attemptOpen(Wallet wallet, String amount) {
        return openFunding.open(UuidV7.generate(), wallet.customerId(), TestMoney.inr(amount));
    }

    private Funding topUp(Wallet wallet, Money amount) {
        Funding pending = open(wallet, amount.toPlainString());
        FundWallet.Result result = fundWallet.fund(pending.id());
        if (!(result instanceof FundWallet.Completed)) {
            throw new IllegalStateException("Completing the test Funding failed: " + result);
        }
        return result.funding();
    }

    private static Money min(Money a, Money b) {
        return a.compareTo(b) <= 0 ? a : b;
    }
}
