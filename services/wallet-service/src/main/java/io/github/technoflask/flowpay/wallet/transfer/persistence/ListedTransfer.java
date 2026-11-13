package io.github.technoflask.flowpay.wallet.transfer.persistence;

import io.github.technoflask.flowpay.platform.authz.TransferResource;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import java.util.Objects;

/**
 * A Transfer a query found for Activity: the item to show, and what the {@code VIEW_TRANSFER}
 * policy reads before it may be shown.
 */
public record ListedTransfer(ActivityItem item, TransferResource resource) {

    public ListedTransfer {
        Objects.requireNonNull(item, "item");
        Objects.requireNonNull(resource, "resource");
    }
}
