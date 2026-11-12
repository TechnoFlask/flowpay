package io.github.technoflask.flowpay.wallet.transfer.usecase;

import io.github.technoflask.flowpay.platform.Authorizer;
import io.github.technoflask.flowpay.platform.authz.Action;
import io.github.technoflask.flowpay.platform.authz.TransferResource;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferRepository;
import io.github.technoflask.flowpay.wallet.transfer.persistence.TransferRepository.WithParties;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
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
     * @param counterpartyHandle the other party's current Handle
     * @param decline what the sender may be told, for a Declined Transfer; only its sender ever
     *     sees one
     */
    public record View(
            Transfer transfer,
            Direction direction,
            String counterpartyHandle,
            Optional<SenderDecline> decline) {

        public View {
            Objects.requireNonNull(transfer, "transfer");
            Objects.requireNonNull(direction, "direction");
            Objects.requireNonNull(counterpartyHandle, "counterpartyHandle");
            Objects.requireNonNull(decline, "decline");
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
        return transfers
                .findForParty(transferId, customerId)
                .map(
                        found -> {
                            Transfer transfer = found.transfer();
                            authorizer.enforce(
                                    Action.VIEW_TRANSFER,
                                    new TransferResource(
                                            found.senderCustomerId(),
                                            found.recipientCustomerId(),
                                            transfer.status() == TransferStatus.COMPLETED));
                            return view(found, customerId);
                        });
    }

    private static View view(WithParties found, UUID customerId) {
        boolean sent = found.senderCustomerId().equals(customerId);
        return new View(
                found.transfer(),
                sent ? Direction.SENT : Direction.RECEIVED,
                sent ? found.recipientHandle() : found.senderHandle(),
                sent ? found.transfer().senderDecline() : Optional.empty());
    }
}
