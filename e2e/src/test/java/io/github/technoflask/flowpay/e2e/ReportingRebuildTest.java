package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.e2e.AdminSummary.Snapshot;
import io.github.technoflask.flowpay.e2e.Customers.Customer;
import io.github.technoflask.flowpay.e2e.Disputes.Dispute;
import java.time.Duration;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.ClassOrderer;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * reporting-service's database rebuilt from Kafka gives the same summary (#70, ADR-0014): the
 * projections are only a copy of the events, as far back as the topics keep them.
 *
 * <p>Runs last ({@link ClassOrderer.OrderAnnotation}, junit-platform.properties), on everything the
 * other tests made, and makes a little of every kind itself so it also stands alone. Nothing else
 * may move money while it runs: it compares whole summaries.
 *
 * <ol>
 *   <li><b>A replay onto the rows</b>, schema.md's documented rebuild: forget the inbox and the
 *       offsets, keep the rows. Every event comes again and must change nothing.
 *   <li><b>A replay into an empty database</b>: every row gone. schema.md forbids truncating in
 *       production, where the topics keep 7 days and older rows would be lost; here every event is
 *       minutes old, within retention, so the replay must bring back every row.
 * </ol>
 */
@ExtendWith(Stack.class)
@Order(Integer.MAX_VALUE)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReportingRebuildTest {

    /** The whole range: every fact any test made is on today or yesterday, but check them all. */
    private static final int ALL_DAYS = 31;

    private static final Duration REPLAYED = Duration.ofSeconds(90);

    private static String admin;
    private static Snapshot built;
    private static long processed;

    @BeforeAll
    static void somethingOfEveryKind() {
        admin = Staff.admin();
        Customer asha = Customers.withOpenWallet();
        Customer ravi = Customers.withOpenWallet();
        TopUps.funded(asha, "120.00");
        Wallets.send(asha, Wallets.handle(ravi), "20.00");
        Dispute open = Disputes.on(TopUps.funded(ravi, "130.00"));
        Disputes.deliver(open.opened());
        Dispute won = Disputes.on(TopUps.funded(ravi, "135.00"));
        Disputes.deliver(won.opened());
        Disputes.deliver(won.closed("won"));
        Dispute lost = Disputes.on(TopUps.funded(asha, "145.00"));
        Disputes.deliver(lost.opened());
        Disputes.deliver(lost.closed("lost"));
    }

    @Test
    @Order(1)
    void aReplayOntoTheRowsChangesNothing() {
        rememberTheSummary();

        ReportingProjections.stop();
        ReportingProjections.forgetProcessed();
        ReportingProjections.forgetOffsets();
        ReportingProjections.start();

        assertReplayedToTheSameSummary();
    }

    @Test
    @Order(2)
    void aReplayIntoAnEmptyDatabaseBringsEveryRowBack() {
        rememberTheSummary();

        ReportingProjections.stop();
        ReportingProjections.wipe();
        assertThat(ReportingProjections.inboxRows()).isZero();
        ReportingProjections.forgetOffsets();
        ReportingProjections.start();

        assertReplayedToTheSameSummary();
    }

    private static void rememberTheSummary() {
        built = AdminSummary.quiet(admin, ALL_DAYS);
        processed = ReportingProjections.inboxRows();
        assertThat(processed).as("events processed before the rebuild").isPositive();
    }

    /** The inbox fills back to its count, so every event came again; then the same summary. */
    private static void assertReplayedToTheSameSummary() {
        await().atMost(REPLAYED)
                .pollInterval(Duration.ofSeconds(2))
                .untilAsserted(
                        () -> assertThat(ReportingProjections.inboxRows()).isEqualTo(processed));
        assertThat(AdminSummary.quiet(admin, ALL_DAYS)).isEqualTo(built);
    }
}
