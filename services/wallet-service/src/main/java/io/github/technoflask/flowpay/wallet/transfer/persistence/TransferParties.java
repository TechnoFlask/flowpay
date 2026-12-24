package io.github.technoflask.flowpay.wallet.transfer.persistence;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.jooq.tables.records.TransferRecord;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.math.BigDecimal;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * A {@code transfer} row as a Transfer with its two parties' Customers, for every query of this
 * package. The Customers are the row's own snapshot, taken when the Transfer was made, never what
 * the query filtered on.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class TransferParties {

    static TransferWithParties withParties(TransferRecord row) {
        return new TransferWithParties(
                transfer(row), row.getSenderCustomerId(), row.getRecipientCustomerId());
    }

    private static Transfer transfer(TransferRecord row) {
        Currency currency = row.getCurrency();
        BigDecimal limitValue = row.getLimitValue();
        String note = row.getNote();
        return new Transfer(
                row.getId(),
                row.getSenderWalletId(),
                row.getRecipientWalletId(),
                new Handle(row.getSenderHandle()),
                new Handle(row.getRecipientHandle()),
                new Money(row.getAmount(), currency),
                row.getStatus(),
                row.getDeclineReason(),
                limitValue == null ? null : new Money(limitValue, currency),
                note == null ? null : new TransferNote(note),
                row.getJournalEntryId(),
                row.getCreatedAt());
    }
}
