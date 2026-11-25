package io.github.technoflask.flowpay.wallet.transfer.domain;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import java.util.Objects;
import java.util.Optional;

/**
 * The business checks a Transfer must pass, in their one order. The first that fails is the
 * Transfer's decline reason.
 *
 * <p><b>Every check on the sender's side runs before any on the recipient's side.</b> Otherwise a
 * sender could probe a recipient for free: with ₹0, or an exhausted Outflow Limit, sending ₹1 would
 * answer either "insufficient" or "cannot receive" while nothing moves, against any Handle. In this
 * order a recipient-side answer reaches only a sender whose Transfer would otherwise have gone
 * through: they hold the money and the Outflow room, and if the recipient is fine the money moves.
 *
 * <p>Within the recipient's side the order only picks the reason kept for audit (the sender sees
 * one code for all three); the Wallet's status comes first as the most serious.
 *
 * <p>Reaching a Limit is allowed; only going over it is declined ({@link LimitTier#wouldExceed}).
 */
public final class TransferChecks {

    private TransferChecks() {}

    /**
     * The sender's side, read after the locks.
     *
     * @param mainBalance the Main Balance under its lock
     * @param outflowUsed what the sender sent in Completed Transfers within their Limit Window
     */
    public record SenderFacts(
            WalletStatus status, Money mainBalance, Money outflowUsed, LimitTier tier) {

        public SenderFacts {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(mainBalance, "mainBalance");
            Objects.requireNonNull(outflowUsed, "outflowUsed");
            Objects.requireNonNull(tier, "tier");
        }
    }

    /**
     * The recipient's side, read after the locks on all of the recipient's Ledger Accounts.
     *
     * @param inflowUsed what the recipient received in Completed Transfers within their Limit
     *     Window
     * @param held what the recipient holds across all their Customer Ledger Accounts
     * @param reserved Balance Cap headroom promised to money the recipient does not hold yet (their
     *     Pending Fundings, S-18.3)
     */
    public record RecipientFacts(
            WalletStatus status, Money inflowUsed, Money held, Money reserved, LimitTier tier) {

        public RecipientFacts {
            Objects.requireNonNull(status, "status");
            Objects.requireNonNull(inflowUsed, "inflowUsed");
            Objects.requireNonNull(held, "held");
            Objects.requireNonNull(reserved, "reserved");
            Objects.requireNonNull(tier, "tier");
        }
    }

    /**
     * What the checks under the locks decide on, all read after the locks were taken, so it stays
     * true until the Transfer commits.
     */
    public record UnderLocks(Money amount, SenderFacts sender, RecipientFacts recipient) {

        public UnderLocks {
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(sender, "sender");
            Objects.requireNonNull(recipient, "recipient");
        }
    }

    /**
     * The one check that needs no lock: the amount against the sender's Transfer Maximum. Neither
     * changes while the Transfer runs, so it is checked before anything is locked.
     */
    public static Optional<TransferDecline> beforeLocks(Money amount, LimitTier senderTier) {
        Money maximum = senderTier.transferMaximum();
        // One Transfer on its own: nothing came before it in the window.
        if (LimitTier.wouldExceed(Money.zero(amount.currency()), amount, maximum)) {
            return Optional.of(
                    TransferDecline.atLimit(
                            TransferDeclineReason.WALLET_TRANSFER_MAXIMUM_EXCEEDED, maximum));
        }
        return Optional.empty();
    }

    /** The first failing check under the locks, or empty if the Transfer may complete. */
    public static Optional<TransferDecline> firstFailure(UnderLocks facts) {
        Money amount = facts.amount();
        SenderFacts sender = facts.sender();
        RecipientFacts recipient = facts.recipient();

        // The sender's side: their own state, their own money, their own Limits.
        if (!sender.status().movesMoney()) {
            return Optional.of(TransferDecline.of(TransferDeclineReason.WALLET_SENDER_NOT_OPEN));
        }
        if (sender.mainBalance().compareTo(amount) < 0) {
            return Optional.of(
                    TransferDecline.of(TransferDeclineReason.WALLET_INSUFFICIENT_MAIN_BALANCE));
        }
        Money outflowLimit = sender.tier().outflowLimit();
        if (LimitTier.wouldExceed(sender.outflowUsed(), amount, outflowLimit)) {
            return Optional.of(
                    TransferDecline.atLimit(
                            TransferDeclineReason.WALLET_OUTFLOW_LIMIT_EXCEEDED, outflowLimit));
        }

        // The recipient's side, only for a Transfer that would otherwise go through.
        if (!recipient.status().movesMoney()) {
            return Optional.of(TransferDecline.of(TransferDeclineReason.WALLET_RECIPIENT_NOT_OPEN));
        }
        Money inflowLimit = recipient.tier().inflowLimit();
        if (LimitTier.wouldExceed(recipient.inflowUsed(), amount, inflowLimit)) {
            return Optional.of(
                    TransferDecline.atLimit(
                            TransferDeclineReason.WALLET_INFLOW_LIMIT_EXCEEDED, inflowLimit));
        }
        Money balanceCap = recipient.tier().balanceCap();
        // What the recipient would hold once every promise arrives, not only what it holds now.
        Money promised = recipient.held().plus(recipient.reserved());
        if (LimitTier.wouldExceed(promised, amount, balanceCap)) {
            return Optional.of(
                    TransferDecline.atLimit(
                            TransferDeclineReason.WALLET_BALANCE_CAP_EXCEEDED, balanceCap));
        }

        return Optional.empty();
    }
}
