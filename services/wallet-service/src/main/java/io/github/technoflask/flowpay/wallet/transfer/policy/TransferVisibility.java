package io.github.technoflask.flowpay.wallet.transfer.policy;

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
 * Who may see a Transfer: the {@link Action#VIEW_TRANSFER} policy's resource, built in one place,
 * and the check of every Transfer Activity is about to show, so the policy decides lists as it
 * decides one Transfer (ADR-0010). The queries already filter to what the caller may see, as a
 * {@code WHERE} sits under row-level security; the policy is the authority. A Deny on a list means
 * a query and the policy disagree, a bug: the page fails rather than show the Transfer, and is
 * never quietly cut short.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class TransferVisibility {

    private final Authorizer authorizer;

    /** What the {@link Action#VIEW_TRANSFER} policy decides on. */
    public static TransferResource resourceOf(TransferWithParties found) {
        return new TransferResource(
                found.senderCustomerId(),
                found.recipientCustomerId(),
                found.transfer().isCompleted());
    }

    /** The listed Transfers, each one checked; throws if the policy denies any. */
    public List<Transfer> allowed(List<TransferWithParties> listed) {
        return listed.stream().map(this::allowed).toList();
    }

    private Transfer allowed(TransferWithParties listed) {
        Decision decision = authorizer.decide(Action.VIEW_TRANSFER, resourceOf(listed));
        if (decision instanceof Decision.Deny deny) {
            throw new IllegalStateException(
                    "Transfer "
                            + listed.transfer().id()
                            + " was listed, but VIEW_TRANSFER denies it: "
                            + deny.reason());
        }
        return listed.transfer();
    }
}
