package io.github.technoflask.flowpay.wallet.transfer.domain;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import java.util.Objects;
import java.util.Optional;

/**
 * The business checks a Transfer must pass under the locks on both Main Balances, in their one
 * order. The first that fails is the Transfer's decline reason.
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
 * <p>The Transfer Maximum (#37) needs no lock and is checked before locking, in the use case.
 */
public final class TransferChecks {

    private TransferChecks() {}

    /** A failed check: the precise reason, and the broken Limit's value for a Limit reason. */
    public record Decline(TransferDeclineReason reason, Money limitValue) {

        public Decline {
            Objects.requireNonNull(reason, "reason");
            if ((limitValue != null) != reason.isLimit()) {
                throw new IllegalArgumentException(
                        "A Limit decline carries the Limit's value; no other does");
            }
        }

        static Decline of(TransferDeclineReason reason) {
            return new Decline(reason, null);
        }
    }

    /**
     * What the checks decide on, all read after both Main Balances were locked, so it stays true
     * until the Transfer commits.
     *
     * @param senderMainBalance the sender's Main Balance under its lock
     */
    public record UnderLocks(
            Money amount,
            WalletStatus senderStatus,
            Money senderMainBalance,
            WalletStatus recipientStatus) {

        public UnderLocks {
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(senderStatus, "senderStatus");
            Objects.requireNonNull(senderMainBalance, "senderMainBalance");
            Objects.requireNonNull(recipientStatus, "recipientStatus");
        }
    }

    /** The first failing check, or empty if the Transfer may complete. */
    public static Optional<Decline> firstFailure(UnderLocks facts) {
        // The sender's side: their own state, their own money, their own Limits.
        if (!facts.senderStatus().movesMoney()) {
            return Optional.of(Decline.of(TransferDeclineReason.WALLET_SENDER_NOT_OPEN));
        }
        if (facts.senderMainBalance().compareTo(facts.amount()) < 0) {
            return Optional.of(Decline.of(TransferDeclineReason.WALLET_INSUFFICIENT_MAIN_BALANCE));
        }
        // #37: the Outflow Limit, over the Limit Window.

        // The recipient's side, only for a Transfer that would otherwise go through.
        if (!facts.recipientStatus().movesMoney()) {
            return Optional.of(Decline.of(TransferDeclineReason.WALLET_RECIPIENT_NOT_OPEN));
        }
        // #37: the Inflow Limit, over the Limit Window.
        // #37: the Balance Cap, over all the recipient's Customer Ledger Accounts.

        return Optional.empty();
    }
}
