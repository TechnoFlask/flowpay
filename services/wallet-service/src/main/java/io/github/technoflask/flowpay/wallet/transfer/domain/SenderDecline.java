package io.github.technoflask.flowpay.wallet.transfer.domain;

import io.github.technoflask.flowpay.money.Money;
import java.util.Objects;

/**
 * A Declined Transfer as its sender may see it: the one mapping from the precise reason, used by
 * the API's answer, the Transfer read by id and {@code TransferDeclined}, so they can never differ.
 *
 * <p>Every recipient-side reason becomes {@link Reason#WALLET_RECIPIENT_CANNOT_RECEIVE}, without a
 * Limit value. A sender who learns that the recipient is frozen, or full, learns which accomplice
 * to switch to; the generic code tells them only that this one can't receive.
 *
 * @param limitValue the sender's own broken Limit's value, for the sender's Limit reasons; null
 *     otherwise (and always for the recipient's: their Limits are theirs)
 */
public record SenderDecline(Reason reason, Money limitValue) {

    /** The codes a sender sees, as problem {@code code}s and in {@code TransferDeclined}. */
    public enum Reason {
        WALLET_SENDER_NOT_OPEN,
        WALLET_INSUFFICIENT_MAIN_BALANCE,
        WALLET_TRANSFER_MAXIMUM_EXCEEDED,
        WALLET_OUTFLOW_LIMIT_EXCEEDED,
        WALLET_RECIPIENT_CANNOT_RECEIVE
    }

    public SenderDecline {
        Objects.requireNonNull(reason, "reason");
    }

    /**
     * @param limitValue the value recorded with the decline, or null
     */
    public static SenderDecline of(TransferDeclineReason precise, Money limitValue) {
        return switch (precise) {
            case WALLET_SENDER_NOT_OPEN -> new SenderDecline(Reason.WALLET_SENDER_NOT_OPEN, null);
            case WALLET_INSUFFICIENT_MAIN_BALANCE ->
                    new SenderDecline(Reason.WALLET_INSUFFICIENT_MAIN_BALANCE, null);
            case WALLET_TRANSFER_MAXIMUM_EXCEEDED ->
                    new SenderDecline(Reason.WALLET_TRANSFER_MAXIMUM_EXCEEDED, limitValue);
            case WALLET_OUTFLOW_LIMIT_EXCEEDED ->
                    new SenderDecline(Reason.WALLET_OUTFLOW_LIMIT_EXCEEDED, limitValue);
            case WALLET_RECIPIENT_NOT_OPEN,
                    WALLET_INFLOW_LIMIT_EXCEEDED,
                    WALLET_BALANCE_CAP_EXCEEDED ->
                    new SenderDecline(Reason.WALLET_RECIPIENT_CANNOT_RECEIVE, null);
        };
    }
}
