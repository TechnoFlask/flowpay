package io.github.technoflask.flowpay.wallet.transfer.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.Transfer.TRANSFER;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import io.github.technoflask.flowpay.wallet.transfer.domain.Transfer;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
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

    /**
     * @param senderCustomerId the sender's Customer, kept with the Transfer like the Handles
     * @param recipientCustomerId the recipient's Customer, likewise
     */
    public void insert(Transfer transfer, UUID senderCustomerId, UUID recipientCustomerId) {
        Money limitValue = transfer.limitValue();
        TransferNote note = transfer.note();
        dsl.insertInto(TRANSFER)
                .set(TRANSFER.ID, transfer.id())
                .set(TRANSFER.SENDER_WALLET_ID, transfer.senderWalletId())
                .set(TRANSFER.RECIPIENT_WALLET_ID, transfer.recipientWalletId())
                .set(TRANSFER.SENDER_CUSTOMER_ID, senderCustomerId)
                .set(TRANSFER.RECIPIENT_CUSTOMER_ID, recipientCustomerId)
                .set(TRANSFER.SENDER_HANDLE, transfer.senderHandle().value())
                .set(TRANSFER.RECIPIENT_HANDLE, transfer.recipientHandle().value())
                .set(TRANSFER.AMOUNT, transfer.amount().amount())
                .set(TRANSFER.CURRENCY, transfer.amount().currency())
                .set(TRANSFER.STATUS, transfer.status())
                .set(TRANSFER.DECLINE_REASON, transfer.declineReason())
                .set(TRANSFER.LIMIT_VALUE, limitValue == null ? null : limitValue.amount())
                .set(TRANSFER.NOTE, note == null ? null : note.value())
                .set(TRANSFER.JOURNAL_ENTRY_ID, transfer.journalEntryId())
                .set(TRANSFER.CREATED_AT, Timestamps.stored(transfer.createdAt()))
                .execute();
    }

    /**
     * The Transfer if the Customer is one of its parties; empty for anyone else, exactly as for an
     * id that does not exist. Scoping the query to the caller means a missed policy check still
     * cannot reach another Customer's Transfer (ADR-0010); the policy then decides what a party may
     * see.
     */
    public Optional<TransferWithParties> findForParty(UUID transferId, UUID customerId) {
        Condition callerIsAParty =
                TRANSFER.SENDER_CUSTOMER_ID
                        .eq(customerId)
                        .or(TRANSFER.RECIPIENT_CUSTOMER_ID.eq(customerId));
        return dsl.selectFrom(TRANSFER)
                .where(TRANSFER.ID.eq(transferId))
                .and(callerIsAParty)
                .fetchOptional(TransferParties::withParties);
    }

    /**
     * The sum of the Wallet's sent Transfers in this status whose {@code created_at} is after
     * {@code since}, with no upper bound. All of a Wallet's Transfers are in its tier's currency,
     * so there is no currency filter, which keeps the query on its index alone.
     */
    public Money sumSentSince(
            UUID walletId, TransferStatus status, Instant since, Currency currency) {
        return sum(TRANSFER.SENDER_WALLET_ID.eq(walletId), status, since, currency);
    }

    /** As {@link #sumSentSince}, for the Transfers the Wallet received. */
    public Money sumReceivedSince(
            UUID walletId, TransferStatus status, Instant since, Currency currency) {
        return sum(TRANSFER.RECIPIENT_WALLET_ID.eq(walletId), status, since, currency);
    }

    private Money sum(Condition party, TransferStatus status, Instant since, Currency currency) {
        BigDecimal sum =
                dsl.select(DSL.coalesce(DSL.sum(TRANSFER.AMOUNT), BigDecimal.ZERO))
                        .from(TRANSFER)
                        .where(party)
                        .and(TransferConditions.statusIs(status))
                        .and(TRANSFER.CREATED_AT.gt(Timestamps.stored(since)))
                        .fetchSingle()
                        .value1();
        return new Money(sum, currency);
    }
}
