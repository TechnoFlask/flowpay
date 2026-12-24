package io.github.technoflask.flowpay.wallet.transfer.domain;

import io.github.technoflask.flowpay.money.Money;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Why a Transfer was Declined, precisely: what {@link TransferChecks} found and what the Transfer
 * records for audit. Never shown to the sender as is; {@link SenderDecline} is what they see.
 *
 * <p>The three decline types, in the order a Declined Transfer meets them:
 *
 * <ol>
 *   <li>{@code TransferDecline}: the precise reason, from the checks, stored on the Transfer;
 *   <li>{@link SenderDecline}: the same decline as the sender may see it;
 *   <li>{@code SendTransfer.Declined}: the use case's result, carrying the recorded Transfer.
 * </ol>
 *
 * @param limitValue the broken Limit's value at the time, set exactly for a Limit reason
 */
public record TransferDecline(TransferDeclineReason reason, @Nullable Money limitValue) {

    public TransferDecline {
        Objects.requireNonNull(reason, "reason");
        if (reason.isLimit() && limitValue == null) {
            throw new IllegalArgumentException("A Limit decline carries the Limit's value");
        }
        if (!reason.isLimit() && limitValue != null) {
            throw new IllegalArgumentException("Only a Limit decline carries a Limit's value");
        }
    }

    /** A decline that is not about a Limit, so it has no Limit value. */
    static TransferDecline of(TransferDeclineReason reason) {
        return new TransferDecline(reason, null);
    }

    /** A decline by a Limit, with the Limit's value at the time. */
    static TransferDecline atLimit(TransferDeclineReason reason, Money limitValue) {
        return new TransferDecline(reason, Objects.requireNonNull(limitValue, "limitValue"));
    }

    /** This decline as its sender may see it. */
    public SenderDecline shownToSender() {
        return SenderDecline.of(reason, limitValue);
    }
}
