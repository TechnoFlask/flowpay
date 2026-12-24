package io.github.technoflask.flowpay.wallet.transfer.domain;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import java.util.Objects;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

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
 * <p>On the sender's side the Wallet's status comes first, so a FROZEN or CLOSED sender is told
 * that, whatever the amount. Within the recipient's side the order only picks the reason kept for
 * audit (the sender sees one code for all three); the Wallet's status comes first as the most
 * serious.
 *
 * <p>Reaching a Limit is allowed; only going over it is declined ({@link Money#exceeds}).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TransferChecks {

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
     *     Pending Fundings)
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
     * What the checks decide on, all read after the locks were taken, so it stays true until the
     * Transfer commits.
     */
    public record UnderLocks(Money amount, SenderFacts sender, RecipientFacts recipient) {

        public UnderLocks {
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(sender, "sender");
            Objects.requireNonNull(recipient, "recipient");
        }
    }

    /** The first failing check, or empty if the Transfer may complete. */
    public static Optional<TransferDecline> firstFailure(UnderLocks facts) {
        Money amount = facts.amount();
        SenderFacts sender = facts.sender();
        RecipientFacts recipient = facts.recipient();

        // The sender's side: their own state, their own money, their own Limits.
        if (!sender.status().movesMoney()) {
            return Optional.of(TransferDecline.of(TransferDeclineReason.WALLET_SENDER_NOT_OPEN));
        }
        Money maximum = sender.tier().transferMaximum();
        if (amount.exceeds(maximum)) {
            return Optional.of(
                    TransferDecline.atLimit(
                            TransferDeclineReason.WALLET_TRANSFER_MAXIMUM_EXCEEDED, maximum));
        }
        if (sender.mainBalance().compareTo(amount) < 0) {
            return Optional.of(
                    TransferDecline.of(TransferDeclineReason.WALLET_INSUFFICIENT_MAIN_BALANCE));
        }
        Money outflowLimit = sender.tier().outflowLimit();
        if (sender.outflowUsed().plus(amount).exceeds(outflowLimit)) {
            return Optional.of(
                    TransferDecline.atLimit(
                            TransferDeclineReason.WALLET_OUTFLOW_LIMIT_EXCEEDED, outflowLimit));
        }

        // The recipient's side, only for a Transfer that would otherwise go through.
        if (!recipient.status().movesMoney()) {
            return Optional.of(TransferDecline.of(TransferDeclineReason.WALLET_RECIPIENT_NOT_OPEN));
        }
        Money inflowLimit = recipient.tier().inflowLimit();
        if (recipient.inflowUsed().plus(amount).exceeds(inflowLimit)) {
            return Optional.of(
                    TransferDecline.atLimit(
                            TransferDeclineReason.WALLET_INFLOW_LIMIT_EXCEEDED, inflowLimit));
        }
        Money balanceCap = recipient.tier().balanceCap();
        // What the recipient would hold once every promise arrives, not only what it holds now.
        Money promised = recipient.held().plus(recipient.reserved());
        if (promised.plus(amount).exceeds(balanceCap)) {
            return Optional.of(
                    TransferDecline.atLimit(
                            TransferDeclineReason.WALLET_BALANCE_CAP_EXCEEDED, balanceCap));
        }

        return Optional.empty();
    }
}
