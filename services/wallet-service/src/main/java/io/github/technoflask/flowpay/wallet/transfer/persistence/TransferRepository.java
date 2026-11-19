package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;
import static io.github.technoflask.flowpay.wallet.transfer.persistence.TransferParties.RECIPIENT;
import static io.github.technoflask.flowpay.wallet.transfer.persistence.TransferParties.SENDER;
import static io.github.technoflask.flowpay.wallet.transfer.persistence.TransferParties.TRANSFER_WITH_PARTIES;

import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes {@code transfer}. Insert-only: a decided Transfer never changes ({@code
 * wallet_app} has no UPDATE on it). Activity reads it through {@link SentTransfersQuery} and {@link
 * ReceivedTransfersQuery}.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class TransferRepository {

    private final DSLContext dsl;

    public void insert(Transfer transfer) {
        dsl.insertInto(TRANSFER)
                .set(TRANSFER.ID, transfer.id())
                .set(TRANSFER.SENDER_WALLET_ID, transfer.senderWalletId())
                .set(TRANSFER.RECIPIENT_WALLET_ID, transfer.recipientWalletId())
                .set(TRANSFER.SENDER_HANDLE, transfer.senderHandle().value())
                .set(TRANSFER.RECIPIENT_HANDLE, transfer.recipientHandle().value())
                .set(TRANSFER.AMOUNT, transfer.amount().amount())
                .set(TRANSFER.CURRENCY, transfer.amount().currency().name())
                .set(TRANSFER.STATUS, transfer.status().name())
                .set(
                        TRANSFER.DECLINE_REASON,
                        transfer.declineReason() == null ? null : transfer.declineReason().name())
                .set(
                        TRANSFER.LIMIT_VALUE,
                        transfer.limitValue() == null ? null : transfer.limitValue().amount())
                .set(TRANSFER.NOTE, transfer.note() == null ? null : transfer.note().value())
                .set(TRANSFER.JOURNAL_ENTRY_ID, transfer.journalEntryId())
                .set(TRANSFER.CREATED_AT, Timestamps.toColumn(transfer.createdAt()))
                .execute();
    }

    /**
     * The Transfer if the Customer is one of its parties; empty for anyone else, exactly as for an
     * id that does not exist. Scoping the query to the caller means a missed policy check still
     * cannot reach another Customer's Transfer (ADR-0010); the policy then decides what a party may
     * see.
     */
    public Optional<TransferWithParties> findForParty(UUID transferId, UUID customerId) {
        Condition isThisTransfer = TRANSFER.ID.eq(transferId);
        Condition callerIsAParty =
                SENDER.CUSTOMER_ID.eq(customerId).or(RECIPIENT.CUSTOMER_ID.eq(customerId));
        return dsl.select(TransferParties.COLUMNS)
                .from(TRANSFER_WITH_PARTIES)
                .where(isThisTransfer)
                .and(callerIsAParty)
                .fetchOptional(TransferParties::withParties);
    }
}
