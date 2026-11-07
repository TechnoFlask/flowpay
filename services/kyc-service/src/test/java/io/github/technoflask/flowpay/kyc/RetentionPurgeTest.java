package io.github.technoflask.flowpay.kyc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.retention.RetentionPurge;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The outbox and inbox purges against the kyc schema, with the service's retention: 7 days for the
 * outbox, 14 for the inbox.
 */
@SpringBootTest
class RetentionPurgeTest {

    private static final String TYPE = "flowpay.kyc.PurgeTest";
    private static final String GROUP = "kyc-service.purge-test";

    @Autowired
    @Qualifier("outboxPurge")
    private RetentionPurge outboxPurge;

    @Autowired
    @Qualifier("inboxPurge")
    private RetentionPurge inboxPurge;

    @Autowired private DSLContext dsl;
    @Autowired private DataSource dataSource;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
    }

    @Test
    void deletesOutboxRowsPastRetentionInBatchesAndKeepsTheRest() {
        // More than two batches, so the loop has to continue past a full one.
        insertOutboxRows(2500, "8 days");
        UUID recent = insertOutboxRows(1, "6 days");

        assertThat(outboxPurge.purge()).isGreaterThanOrEqualTo(2500);

        assertThat(countOutboxOlderThan("7 days")).isZero();
        assertThat(dsl.fetchExists(dsl.selectFrom("outbox").where("id = ?", recent))).isTrue();
    }

    @Test
    void skipsTheRunWhileAnotherInstanceIsPurging() throws Exception {
        insertOutboxRows(10, "8 days");
        String lockKey = RetentionPurge.lockKey("outbox");

        try (Connection otherInstance = dataSource.getConnection()) {
            try (Statement lock = otherInstance.createStatement()) {
                lock.execute("SELECT pg_advisory_lock(" + lockKey + ")");
            }

            assertThat(outboxPurge.purge()).isZero();
            assertThat(countOutboxOlderThan("7 days")).isEqualTo(10);

            try (Statement unlock = otherInstance.createStatement()) {
                unlock.execute("SELECT pg_advisory_unlock(" + lockKey + ")");
            }
        }

        assertThat(outboxPurge.purge()).isGreaterThanOrEqualTo(10);
        assertThat(countOutboxOlderThan("7 days")).isZero();
    }

    @Test
    void deletesInboxRowsPastRetentionAndKeepsTheRest() {
        insertInboxRows(1500, "15 days");
        insertInboxRows(5, "13 days");

        assertThat(inboxPurge.purge()).isGreaterThanOrEqualTo(1500);

        assertThat(countInboxOlderThan("14 days")).isZero();
        assertThat(countInboxOlderThan("12 days")).isEqualTo(5);
    }

    /** Inserts rows that occurred {@code age} ago; returns the ID of one of them. */
    private UUID insertOutboxRows(int count, String age) {
        return dsl.resultQuery(
                        """
                        INSERT INTO outbox (id, aggregate_type, aggregate_id, type, event_version,
                                            payload, occurred_at)
                        SELECT gen_random_uuid(), 'application', gen_random_uuid(), ?, 1, '{}',
                               now() - ?::interval
                        FROM generate_series(1, ?)
                        RETURNING id
                        """,
                        TYPE,
                        age,
                        count)
                .fetch()
                .getFirst()
                .get(0, UUID.class);
    }

    private int countOutboxOlderThan(String age) {
        return dsl.fetchCount(
                dsl.selectFrom("outbox")
                        .where("type = ? AND occurred_at < now() - ?::interval", TYPE, age));
    }

    private void insertInboxRows(int count, String age) {
        dsl.execute(
                """
                INSERT INTO inbox (consumer_group, event_id, processed_at)
                SELECT ?, gen_random_uuid(), now() - ?::interval
                FROM generate_series(1, ?)
                """,
                GROUP,
                age,
                count);
    }

    private int countInboxOlderThan(String age) {
        return dsl.fetchCount(
                dsl.selectFrom("inbox")
                        .where(
                                "consumer_group = ? AND processed_at < now() - ?::interval",
                                GROUP,
                                age));
    }
}
