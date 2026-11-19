package io.github.technoflask.flowpay.wallet.transfer.persistence;

import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import java.util.Objects;
import java.util.UUID;

/**
 * A Transfer as stored, with its two parties' Customers, taken from the row itself, never from what
 * the query filtered on. Plain facts: the use case decides from them what a policy reads and what
 * each party is shown.
 */
public record TransferWithParties(
        Transfer transfer, UUID senderCustomerId, UUID recipientCustomerId) {

    public TransferWithParties {
        Objects.requireNonNull(transfer, "transfer");
        Objects.requireNonNull(senderCustomerId, "senderCustomerId");
        Objects.requireNonNull(recipientCustomerId, "recipientCustomerId");
    }
}
