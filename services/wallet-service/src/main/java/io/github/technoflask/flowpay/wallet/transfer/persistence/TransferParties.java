package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Wallet.WALLET;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.jooq.tables.Wallet;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.jooq.Record;
import org.jooq.SelectFieldOrAsterisk;
import org.jooq.Table;

/**
 * A Transfer joined to its two parties' Wallets, for the queries that return who a Transfer's
 * parties are. Those Customer IDs are taken from the row itself, never from what the query filtered
 * on.
 */
final class TransferParties {

    static final Wallet SENDER = WALLET.as("sender");
    static final Wallet RECIPIENT = WALLET.as("recipient");

    static final Table<Record> TRANSFER_WITH_PARTIES =
            TRANSFER.join(SENDER)
                    .on(SENDER.ID.eq(TRANSFER.SENDER_WALLET_ID))
                    .join(RECIPIENT)
                    .on(RECIPIENT.ID.eq(TRANSFER.RECIPIENT_WALLET_ID));

    /** What a query selects for {@link #withParties}: the whole Transfer and both Customers. */
    static final List<SelectFieldOrAsterisk> COLUMNS =
            List.of(TRANSFER.asterisk(), SENDER.CUSTOMER_ID, RECIPIENT.CUSTOMER_ID);

    private TransferParties() {}

    /** A row selected with {@link #COLUMNS}. */
    static TransferWithParties withParties(Record row) {
        Transfer transfer = transfer(row);
        UUID senderCustomerId = row.get(SENDER.CUSTOMER_ID);
        UUID recipientCustomerId = row.get(RECIPIENT.CUSTOMER_ID);
        return new TransferWithParties(transfer, senderCustomerId, recipientCustomerId);
    }

    private static Transfer transfer(Record row) {
        Currency currency = Currency.valueOf(row.get(TRANSFER.CURRENCY));
        String reason = row.get(TRANSFER.DECLINE_REASON);
        BigDecimal limitValue = row.get(TRANSFER.LIMIT_VALUE);
        String note = row.get(TRANSFER.NOTE);
        return new Transfer(
                row.get(TRANSFER.ID),
                row.get(TRANSFER.SENDER_WALLET_ID),
                row.get(TRANSFER.RECIPIENT_WALLET_ID),
                new Handle(row.get(TRANSFER.SENDER_HANDLE)),
                new Handle(row.get(TRANSFER.RECIPIENT_HANDLE)),
                new Money(row.get(TRANSFER.AMOUNT), currency),
                TransferStatus.valueOf(row.get(TRANSFER.STATUS)),
                reason == null ? null : TransferDeclineReason.valueOf(reason),
                limitValue == null ? null : new Money(limitValue, currency),
                note == null ? null : new TransferNote(note),
                row.get(TRANSFER.JOURNAL_ENTRY_ID),
                row.get(TRANSFER.CREATED_AT).toInstant());
    }
}
