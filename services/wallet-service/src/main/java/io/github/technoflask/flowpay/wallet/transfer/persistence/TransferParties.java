package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Wallet.WALLET;

import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.jooq.tables.Wallet;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import java.util.UUID;
import org.jooq.Record;
import org.jooq.Table;

/**
 * A Transfer joined to its two parties' Wallets, for the queries that return who a Transfer's
 * parties are. Those Customer IDs and the status are taken from the row itself, never from what the
 * query filtered on.
 */
final class TransferParties {

    static final Wallet SENDER = WALLET.as("sender");
    static final Wallet RECIPIENT = WALLET.as("recipient");

    static final Table<Record> TRANSFER_WITH_PARTIES =
            TRANSFER.join(SENDER)
                    .on(SENDER.ID.eq(TRANSFER.SENDER_WALLET_ID))
                    .join(RECIPIENT)
                    .on(RECIPIENT.ID.eq(TRANSFER.RECIPIENT_WALLET_ID));

    private TransferParties() {}

    /** The item, with its row's parties and status; the query must select all three. */
    static ListedTransfer listed(ActivityItem item, Record row) {
        UUID senderCustomerId = row.get(SENDER.CUSTOMER_ID);
        UUID recipientCustomerId = row.get(RECIPIENT.CUSTOMER_ID);
        TransferStatus status = TransferStatus.valueOf(row.get(TRANSFER.STATUS));
        return new ListedTransfer(item, senderCustomerId, recipientCustomerId, status);
    }
}
