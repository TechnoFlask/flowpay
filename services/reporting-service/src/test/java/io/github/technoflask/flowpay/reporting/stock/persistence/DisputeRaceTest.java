package io.github.technoflask.flowpay.reporting.stock.persistence;

import static io.github.technoflask.flowpay.reporting.jooq.Tables.DISPUTE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.reporting.Events;
import io.github.technoflask.flowpay.reporting.ServiceTest;
import io.github.technoflask.flowpay.reporting.stock.domain.Dispute;
import io.github.technoflask.flowpay.reporting.stock.domain.DisputeStatus;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jooq.DSLContext;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Two events for one dispute at once: the second waits on the first's uncommitted row, then
 * compares with what the first committed, not with what it saw when it started.
 */
class DisputeRaceTest extends ServiceTest {

    @Autowired private DisputeRepository disputes;
    @Autowired private DSLContext dsl;
    @Autowired private PlatformTransactionManager transactions;

    @ParameterizedTest(name = "row there: {0}, {1} then {2} leaves {3}")
    @CsvSource({
        "true,  WON,  LOST, WON,  false",
        "true,  LOST, WON,  WON,  true",
        "false, WON,  OPEN, WON,  false",
        "false, OPEN, LOST, LOST, true",
    })
    void theHigherStatusWins(
            boolean rowThere,
            DisputeStatus first,
            DisputeStatus second,
            DisputeStatus left,
            boolean secondMoved)
            throws Exception {
        String id = Events.disputeId();
        if (rowThere) {
            disputes.moveForward(at(id, DisputeStatus.OPEN));
        }

        CompletableFuture<Boolean> racing =
                new TransactionTemplate(transactions)
                        .execute(
                                status -> {
                                    disputes.moveForward(at(id, first));
                                    CompletableFuture<Boolean> other =
                                            CompletableFuture.supplyAsync(
                                                    () -> disputes.moveForward(at(id, second)));
                                    awaitALockedWriter();
                                    return other;
                                });

        assertThat(racing.get(10, TimeUnit.SECONDS)).isEqualTo(secondMoved);
        short stored = dsl.fetchOne(DISPUTE, DISPUTE.DISPUTE_ID.eq(id)).getStatus();
        assertThat(DisputeRepository.statusOf(stored)).isEqualTo(left);
    }

    /** Until a writer of the dispute table waits on a lock: the race is on, not just started. */
    private void awaitALockedWriter() {
        await().atMost(Duration.ofSeconds(10))
                .until(
                        () ->
                                !dsl.fetch(
                                                """
                                                SELECT 1 FROM pg_stat_activity
                                                 WHERE datname = current_database()
                                                   AND wait_event_type = 'Lock'
                                                   AND query ILIKE 'insert into%dispute%'
                                                """)
                                        .isEmpty());
    }

    private static Dispute at(String id, DisputeStatus status) {
        return new Dispute(id, status, new BigDecimal("300.00"), "INR");
    }
}
