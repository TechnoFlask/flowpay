package io.github.technoflask.flowpay.wallet.transfer.usecase;

import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.Decision;
import io.github.technoflask.flowpay.platform.authz.TransferResource;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferWithParties;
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

    /** The listed Transfers, each one checked; throws if the policy denies any. */
    List<Transfer> allowed(List<TransferWithParties> listed) {
        return listed.stream().map(this::allowed).toList();
    }

    private Transfer allowed(TransferWithParties listed) {
        TransferResource resource = resourceOf(listed);
        Decision decision = authorizer.decide(Action.VIEW_TRANSFER, resource);
        if (decision instanceof Decision.Deny deny) {
            throw new IllegalStateException(
                    "Transfer "
                            + listed.transfer().id()
                            + " was listed, but VIEW_TRANSFER denies it: "
                            + deny.reason());
        }
        return listed.transfer();
    }

    /** What the {@link Action#VIEW_TRANSFER} policy decides on. */
    private static TransferResource resourceOf(TransferWithParties listed) {
        return new TransferResource(
                listed.senderCustomerId(),
                listed.recipientCustomerId(),
                listed.transfer().isCompleted());
    }
}
