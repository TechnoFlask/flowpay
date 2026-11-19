package io.github.technoflask.flowpay.wallet.transfer.usecase;

import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.TransferResource;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferRepository;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferWithParties;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * One Transfer, as the caller sees it. The query finds it only for its two parties, and the {@link
 * Action#VIEW_TRANSFER} policy keeps a Declined Transfer from its recipient. Either way, anyone who
 * may not see it gets the answer for a Transfer that does not exist (ADR-0010).
 */
@Service
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class GetTransfer {

    private final TransferRepository transfers;
    private final Authorizer authorizer;

    /** Whether the caller sent or received it. */
    public enum Direction {
        SENT,
        RECEIVED
    }

    /**
     * @param counterpartyHandle the other party's Handle when the Transfer was made
     * @param decline what the sender may be told, for a Declined Transfer; null when Completed, and
     *     always null for its recipient, who never sees one
     */
    public record View(
            Transfer transfer,
            Direction direction,
            Handle counterpartyHandle,
            @Nullable SenderDecline decline) {

        public View {
            Objects.requireNonNull(transfer, "transfer");
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(counterpartyHandle, "counterpartyHandle");
        }

        /** As its sender sees it: the recipient's Handle, and the decline they may be told. */
        public static View forSender(Transfer transfer) {
            return new View(
                    transfer,
                    Direction.SENT,
                    transfer.recipientHandle(),
                    transfer.senderDecline().orElse(null));
        }

        /** As its recipient sees it: the sender's Handle, and never a decline. */
        public static View forRecipient(Transfer transfer) {
            return new View(transfer, Direction.RECEIVED, transfer.senderHandle(), null);
        }
    }

    /**
     * @return empty if there is no such Transfer, or the caller is not one of its parties
     * @throws io.github.technoflask.flowpay.platform.authz.PolicyDeniedException (concealed, a 404
     *     with the same body as a missing Transfer) if the caller is its recipient and it was
     *     Declined
     */
    @Transactional(readOnly = true)
    public Optional<View> get(UUID customerId, UUID transferId) {
        Optional<TransferWithParties> found = transfers.findForParty(transferId, customerId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        TransferWithParties transfer = found.get();
        authorizer.enforce(Action.VIEW_TRANSFER, resourceOf(transfer));
        return Optional.of(view(transfer, customerId));
    }

    /** What the {@link Action#VIEW_TRANSFER} policy decides on. */
    private static TransferResource resourceOf(TransferWithParties found) {
        return new TransferResource(
                found.senderCustomerId(),
                found.recipientCustomerId(),
                found.transfer().isCompleted());
    }

    private static View view(TransferWithParties found, UUID customerId) {
        return found.senderCustomerId().equals(customerId)
                ? View.forSender(found.transfer())
                : View.forRecipient(found.transfer());
    }
}
