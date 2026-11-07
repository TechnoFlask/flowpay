package io.github.technoflask.flowpay.kyc;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.outbox.OutboxPurge;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.sql.Connection;
import java.sql.Statement;
import java.util.UUID;
import javax.sql.DataSource;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The outbox purge against the kyc schema, with the service's 7-day retention. */
@SpringBootTest
class OutboxPurgeTest {

    private static final String TYPE = "flowpay.kyc.PurgeTest";

    @Autowired private OutboxPurge purge;
    @Autowired private DSLContext dsl;
    @Autowired private DataSource dataSource;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
    }

    @Test
    void deletesRowsPastRetentionInBatchesAndKeepsTheRest() {
        // More than two batches, so the loop has to continue past a full one.
        insertRows(2500, "8 days");
        UUID recent = insertRows(1, "6 days");

        assertThat(purge.purge()).isGreaterThanOrEqualTo(2500);

        assertThat(countOlderThan("7 days")).isZero();
        assertThat(dsl.fetchExists(dsl.selectFrom("outbox").where("id = ?", recent))).isTrue();
    }

    @Test
    void skipsTheRunWhileAnotherInstanceIsPurging() throws Exception {
        insertRows(10, "8 days");

        try (Connection otherInstance = dataSource.getConnection()) {
            try (Statement lock = otherInstance.createStatement()) {
                lock.execute("SELECT pg_advisory_lock(" + OutboxPurge.LOCK_KEY + ")");
            }

            assertThat(purge.purge()).isZero();
            assertThat(countOlderThan("7 days")).isEqualTo(10);

            try (Statement unlock = otherInstance.createStatement()) {
                unlock.execute("SELECT pg_advisory_unlock(" + OutboxPurge.LOCK_KEY + ")");
            }
        }

        assertThat(purge.purge()).isGreaterThanOrEqualTo(10);
        assertThat(countOlderThan("7 days")).isZero();
    }

    /** Inserts rows that occurred {@code age} ago; returns the ID of one of them. */
    private UUID insertRows(int count, String age) {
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

    private int countOlderThan(String age) {
        return dsl.fetchCount(
                dsl.selectFrom("outbox")
                        .where("type = ? AND occurred_at < now() - ?::interval", TYPE, age));
    }
}
