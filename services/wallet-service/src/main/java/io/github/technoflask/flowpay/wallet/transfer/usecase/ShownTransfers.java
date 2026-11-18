package io.github.technoflask.flowpay.wallet.transfer.usecase;

import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.Decision;
import io.github.technoflask.flowpay.platform.authz.TransferResource;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import io.github.technoflask.flowpay.wallet.transfer.persistence.ListedTransfer;
import java.util.List;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Asks the {@link Action#VIEW_TRANSFER} policy about every Transfer Activity is about to show, so
 * the policy decides lists as it decides one Transfer (ADR-0010). The queries already filter to
 * what the caller may see, as a {@code WHERE} sits under row-level security; the policy is the
 * authority. A Deny here means a query and the policy disagree, a bug: the page fails rather than
 * show the Transfer, and is never quietly cut short.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ShownTransfers {

    private final Authorizer authorizer;

    List<ActivityItem> items(List<ListedTransfer> listed) {
        return listed.stream().map(this::shown).toList();
    }

    private ActivityItem shown(ListedTransfer listed) {
        TransferResource resource = resourceOf(listed);
        Decision decision = authorizer.decide(Action.VIEW_TRANSFER, resource);
        if (decision instanceof Decision.Deny deny) {
            throw new IllegalStateException(
                    "Transfer "
                            + listed.item().id()
                            + " was listed, but VIEW_TRANSFER denies it: "
                            + deny.reason());
        }
        return listed.item();
    }

    /** What the {@link Action#VIEW_TRANSFER} policy decides on. */
    private static TransferResource resourceOf(ListedTransfer listed) {
        boolean completed = listed.status() == TransferStatus.COMPLETED;
        return new TransferResource(
                listed.senderCustomerId(), listed.recipientCustomerId(), completed);
    }
}
