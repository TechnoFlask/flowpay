package io.github.technoflask.flowpay.platform.outbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Against a Postgres of its own, which keeps almost no WAL for a slot: losing one here must not
 * reach the slots of other tests.
 */
@ExtendWith(OutputCaptureExtension.class)
class ReplicationSlotAlertsTest {

    private static final String SLOT = "test_outbox_slot";
    private static final long BEHIND_BYTES = 500_000;
    private static final String BEHIND_ALERT = "is falling behind";
    private static final String LOST_ALERT = "is lost";

    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:18.6-alpine")
                    .withCommand(
                            "postgres",
                            "-c",
                            "wal_level=logical",
                            "-c",
                            "max_slot_wal_keep_size=1MB");

    private static Connection connection;
    private static DSLContext dsl;

    private final Clock clock = mock(Clock.class);
    private final ReplicationSlotAlerts alerts =
            new ReplicationSlotAlerts(dsl, clock, SLOT, BEHIND_BYTES);

    @BeforeAll
    static void connect() throws Exception {
        POSTGRES.start();
        connection = POSTGRES.createConnection("");
        dsl = DSL.using(connection, SQLDialect.POSTGRES);
    }

    @AfterAll
    static void disconnect() throws Exception {
        connection.close();
        POSTGRES.stop();
    }

    @AfterEach
    void dropSlot() {
        dsl.fetch(
                "SELECT pg_drop_replication_slot(slot_name) FROM pg_replication_slots"
                        + " WHERE slot_name = ?",
                SLOT);
    }

    @Test
    void aSlotThatKeepsUpOrIsNotThereYetIsQuiet(CapturedOutput output) {
        checkAfter(Duration.ZERO);
        createSlot();
        checkAfter(Duration.ofMinutes(1));

        assertThat(output).doesNotContain(SLOT);
    }

    @Test
    void aSlotFallingBehindAlertsAtOnceThenOnceADay(CapturedOutput output) {
        createSlot();
        writeWal(BEHIND_BYTES + 1);

        checkAfter(Duration.ZERO);
        checkAfter(Duration.ofHours(23));
        assertThat(output).containsOnlyOnce(BEHIND_ALERT);

        checkAfter(Duration.ofHours(24));
        assertThat(output.getOut().split(BEHIND_ALERT, -1)).hasSize(3);
    }

    @Test
    void losingTheSlotAlertsAtOnceEvenAfterFallingBehind(CapturedOutput output) {
        createSlot();
        writeWal(BEHIND_BYTES + 1);
        checkAfter(Duration.ZERO);

        loseSlot();
        checkAfter(Duration.ofMinutes(1));
        checkAfter(Duration.ofMinutes(2));

        assertThat(output).containsOnlyOnce(BEHIND_ALERT).containsOnlyOnce(LOST_ALERT);
    }

    @Test
    void aRepairedSlotSaysSoAndTheNextLossAlertsAgain(CapturedOutput output) {
        createSlot();
        loseSlot();
        checkAfter(Duration.ZERO);

        dropSlot();
        createSlot();
        checkAfter(Duration.ofMinutes(1));
        assertThat(output).containsOnlyOnce("is keeping up again");

        loseSlot();
        checkAfter(Duration.ofMinutes(2));
        assertThat(output.getOut().split(LOST_ALERT, -1)).hasSize(3);
    }

    private void checkAfter(Duration sinceTheFirst) {
        when(clock.instant()).thenReturn(Instant.EPOCH.plus(sinceTheFirst));
        alerts.run();
    }

    private static void createSlot() {
        dsl.fetch("SELECT pg_create_logical_replication_slot(?, 'pgoutput')", SLOT);
    }

    private static void writeWal(long bytes) {
        dsl.fetch(
                "SELECT pg_logical_emit_message(false, 'test', repeat('x', ?), true)", (int) bytes);
    }

    /** Two WAL segments past the 1 MB it may keep; a checkpoint then drops them. */
    private static void loseSlot() {
        for (int segment = 0; segment < 2; segment++) {
            writeWal(1_000);
            dsl.fetch("SELECT pg_switch_wal()");
        }
        dsl.execute("CHECKPOINT");
        assertThat(
                        dsl.fetchValue(
                                "SELECT wal_status FROM pg_replication_slots WHERE slot_name = ?",
                                SLOT))
                .isEqualTo("lost");
    }
}
