package io.github.technoflask.flowpay.wallet.transfer.api.dto;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.shared.api.MoneyResponse;
import io.github.technoflask.flowpay.wallet.transfer.domain.SenderDecline;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import io.github.technoflask.flowpay.wallet.transfer.usecase.GetTransfer;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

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
public record TransferResponse(
        UUID id,
        String direction,
        String counterpartyHandle,
        MoneyResponse amount,
        @Nullable String note,
        String status,
        @Nullable String declineReason,
        @Nullable MoneyResponse limitValue,
        Instant createdAt) {

    public static TransferResponse of(GetTransfer.View view) {
        Transfer transfer = view.transfer();
        TransferNote note = transfer.note();
        SenderDecline decline = view.decline();
        Money limitValue = decline == null ? null : decline.limitValue();
        return new TransferResponse(
                transfer.id(),
                direction(view.direction()),
                view.counterpartyHandle().value(),
                MoneyResponse.of(transfer.amount()),
                note == null ? null : note.value(),
                status(transfer.status()),
                decline == null ? null : decline.reason().code(),
                limitValue == null ? null : MoneyResponse.of(limitValue),
                transfer.createdAt());
    }

    /** A Transfer the caller just sent, as they would read it back. */
    public static TransferResponse sent(Transfer transfer) {
        return of(GetTransfer.View.forSender(transfer));
    }

    /** Spelled out, so renaming a Java constant never changes the API. */
    private static String direction(GetTransfer.Direction direction) {
        return switch (direction) {
            case SENT -> "SENT";
            case RECEIVED -> "RECEIVED";
        };
    }

    private static String status(TransferStatus status) {
        return switch (status) {
            case COMPLETED -> "COMPLETED";
            case DECLINED -> "DECLINED";
        };
    }
}
