package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Wallet.WALLET;

import io.github.technoflask.flowpay.platform.authz.TransferResource;
import io.github.technoflask.flowpay.wallet.jooq.tables.Wallet;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import org.jooq.Record;
import org.jooq.Table;

/**
 * A Transfer joined to its two parties' Wallets, for the queries that hand a listed Transfer to the
 * {@code VIEW_TRANSFER} policy: it reads the parties' Customer IDs and whether it Completed, taken
 * from the row itself, never from what the query filtered on.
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

    /** What the policy reads about the row; the query must select both parties and the status. */
    static TransferResource resource(Record row) {
        return new TransferResource(
                row.get(SENDER.CUSTOMER_ID),
                row.get(RECIPIENT.CUSTOMER_ID),
                TransferStatus.valueOf(row.get(TRANSFER.STATUS)) == TransferStatus.COMPLETED);
    }
}
