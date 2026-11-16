package io.github.technoflask.flowpay.wallet.ledger.persistence;

import static io.github.technoflask.flowpay.wallet.jooq.tables.JournalEntry.JOURNAL_ENTRY;
import static io.github.technoflask.flowpay.wallet.jooq.tables.Posting.POSTING;

import io.github.technoflask.flowpay.wallet.jooq.tables.records.PostingRecord;
import io.github.technoflask.flowpay.wallet.ledger.domain.JournalEntry;
import io.github.technoflask.flowpay.wallet.ledger.domain.Posting;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.jooq.InsertValuesStep4;
import org.springframework.stereotype.Repository;

/**
 * Writes {@code journal_entry} and its {@code posting}s. Insert-only: {@code wallet_app} has no
 * UPDATE or DELETE on either, so a posted Journal Entry is immutable. The deferred triggers check
 * at commit that the Postings balance.
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class JournalEntryRepository {

    private final DSLContext dsl;

    public void insert(JournalEntry entry) {
        dsl.insertInto(JOURNAL_ENTRY)
                .set(JOURNAL_ENTRY.ID, entry.id())
                .set(JOURNAL_ENTRY.POSTED_AT, column(entry.postedAt()))
                .execute();
        InsertValuesStep4<PostingRecord, UUID, UUID, BigDecimal, String> postings =
                dsl.insertInto(
                        POSTING,
                        POSTING.JOURNAL_ENTRY_ID,
                        POSTING.LEDGER_ACCOUNT_ID,
                        POSTING.AMOUNT,
                        POSTING.CURRENCY);
        for (Posting posting : entry.postings()) {
            postings =
                    postings.values(
                            entry.id(),
                            posting.ledgerAccountId(),
                            posting.amount().amount(),
                            posting.amount().currency().name());
        }
        postings.execute();
    }

    private static OffsetDateTime column(Instant instant) {
        if (!instant.truncatedTo(ChronoUnit.MICROS).equals(instant)) {
            throw new IllegalArgumentException(
                    "Timestamps are stored to the microsecond; truncate before saving");
        }
        return instant.atOffset(ZoneOffset.UTC);
    }
}
