package io.github.technoflask.flowpay.wallet.transfer.api;

import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.usecase.GetTransfer;
import io.github.technoflask.flowpay.wallet.wallet.api.MoneyResponse;
import java.time.Instant;
import java.util.UUID;

/**
 * A Transfer from the caller's side. Data only: the app writes the wording.
 *
 * @param direction {@code SENT} or {@code RECEIVED}
 * @param counterpartyHandle the other party's Handle when the Transfer was made
 * @param note the sender's note, or null
 * @param status {@code COMPLETED} or {@code DECLINED}; only its sender ever sees a Declined one
 * @param declineReason for a Declined Transfer, the reason as its sender may see it; else null
 * @param limitValue the sender's own broken Limit, for a Limit decline; else null
 */
record TransferResponse(
        UUID id,
        String direction,
        String counterpartyHandle,
        MoneyResponse amount,
        String note,
        String status,
        String declineReason,
        MoneyResponse limitValue,
        Instant createdAt) {

    static TransferResponse of(GetTransfer.View view) {
        Transfer transfer = view.transfer();
        SenderDecline decline = view.decline().orElse(null);
        return new TransferResponse(
                transfer.id(),
                view.direction().name(),
                view.counterpartyHandle().value(),
                MoneyResponse.of(transfer.amount()),
                transfer.note() == null ? null : transfer.note().value(),
                transfer.status().name(),
                decline == null ? null : decline.reason().name(),
                decline == null || decline.limitValue() == null
                        ? null
                        : MoneyResponse.of(decline.limitValue()),
                transfer.createdAt());
    }

    /** A Transfer the caller just sent, as they would read it back. */
    static TransferResponse sent(Transfer transfer) {
        return of(GetTransfer.View.forSender(transfer));
    }
}
