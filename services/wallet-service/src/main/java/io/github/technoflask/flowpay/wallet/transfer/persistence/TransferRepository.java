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
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes {@code transfer}. Insert-only: a decided Transfer never changes ({@code
 * wallet_app} has no UPDATE on it). Activity (#38) reads it directly.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class TransferRepository {

    private final DSLContext dsl;

    /**
     * A Transfer with its two parties' Customers, whom the policy decides on. The Handles each
     * party is shown are the Transfer's own, from when it was made.
     */
    public record WithParties(Transfer transfer, UUID senderCustomerId, UUID recipientCustomerId) {}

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
                .set(TRANSFER.CREATED_AT, column(transfer.createdAt()))
                .execute();
    }

    /**
     * The Transfer if the Customer is one of its parties; empty for anyone else, exactly as for an
     * id that does not exist. Scoping the query to the caller means a missed policy check still
     * cannot reach another Customer's Transfer (ADR-0010); the policy then decides what a party may
     * see.
     */
    public Optional<WithParties> findForParty(UUID transferId, UUID customerId) {
        Wallet sender = WALLET.as("sender");
        Wallet recipient = WALLET.as("recipient");
        return dsl.select(TRANSFER.asterisk())
                .select(sender.CUSTOMER_ID, recipient.CUSTOMER_ID)
                .from(TRANSFER)
                .join(sender)
                .on(sender.ID.eq(TRANSFER.SENDER_WALLET_ID))
                .join(recipient)
                .on(recipient.ID.eq(TRANSFER.RECIPIENT_WALLET_ID))
                .where(TRANSFER.ID.eq(transferId))
                .and(sender.CUSTOMER_ID.eq(customerId).or(recipient.CUSTOMER_ID.eq(customerId)))
                .fetchOptional(
                        row ->
                                new WithParties(
                                        transfer(row),
                                        row.get(sender.CUSTOMER_ID),
                                        row.get(recipient.CUSTOMER_ID)));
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

    private static OffsetDateTime column(Instant instant) {
        if (!instant.truncatedTo(ChronoUnit.MICROS).equals(instant)) {
            throw new IllegalArgumentException(
                    "Timestamps are stored to the microsecond; truncate before saving");
        }
        return instant.atOffset(ZoneOffset.UTC);
    }
}
