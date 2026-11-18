package io.github.technoflask.flowpay.wallet.transfer.persistence;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import java.util.Objects;
import java.util.UUID;

/**
 * A Transfer a query found for Activity: the item to show, and the facts about it that decide who
 * may see it: its two parties' Customers and its real status. Plain facts from the row; the use
 * case turns them into what its policy reads.
 */
public record ListedTransfer(
        ActivityItem item, UUID senderCustomerId, UUID recipientCustomerId, TransferStatus status) {

    public ListedTransfer {
        Objects.requireNonNull(item, "item");
        Objects.requireNonNull(senderCustomerId, "senderCustomerId");
        Objects.requireNonNull(recipientCustomerId, "recipientCustomerId");
        Objects.requireNonNull(status, "status");
    }
}
