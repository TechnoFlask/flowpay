package io.github.technoflask.flowpay.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.technoflask.flowpay.e2e.AdminSummary.Snapshot;
import io.github.technoflask.flowpay.e2e.AdminSummary.Total;
import io.github.technoflask.flowpay.e2e.Customers.Customer;
import io.github.technoflask.flowpay.e2e.Disputes.Dispute;
import io.github.technoflask.flowpay.e2e.TopUps.TopUp;
import java.time.Duration;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

/**
 * The admin dashboard end to end (#70): money moves in wallet-service and payment-service, their
 * events travel through the outbox, Debezium and Kafka, and reporting-service's summary shows them
 * (#66–#69). Only real tokens from Keycloak, so the role checks are the realm's own.
 *
 * <p>Every check is on how much a total grew since a quiet read ({@link AdminSummary}), never on a
 * total, and each is checked twice: once it shows, then again once nothing more is flowing in, so a
 * redelivery or a Declined Transfer that counted late would still fail the test.
 */
@ExtendWith(Stack.class)
class ReportingEndToEndTest {

    private static final String INR = "INR";

    private String admin;
    private Snapshot before;

    @BeforeEach
    void readTheSummaryBefore() {
        admin = Staff.admin();
        before = AdminSummary.quiet(admin);
    }

    /**
     * A pay-in and a Transfer reach the day's totals once each, and the two new Wallets the count.
     * A resent paid webhook and a Declined Transfer add nothing.
     */
    @Test
    void aPayInAndATransferReachTheSummaryOnce() {
        Customer asha = Customers.withOpenWallet();
        Customer ravi = Customers.withOpenWallet();

        TopUp topUp = TopUps.funded(asha, "250.00");
        assertThat(StripeFake.deliver(TopUps.paidEvent(topUp))).isEqualTo(200);
        assertThat(Wallets.attempt(asha, Wallets.handle(ravi), "300.00").status())
                .as("more than Asha has: Declined")
                .isEqualTo(422);
        Wallets.send(asha, Wallets.handle(ravi), "40.00");

        assertGrown(
                after -> {
                    assertThat(after.payInsSince(before, INR)).isEqualTo(Total.of("250.00", 1));
                    assertThat(after.transfersSince(before, INR)).isEqualTo(Total.of("40.00", 1));
                    assertThat(after.walletsSince(before)).isEqualTo(2);
                    assertNoDisputeMoved(after);
                });
    }

    /**
     * OPEN while Stripe has it, then WON: the open count gives it back. A resent win is nothing.
     */
    @Test
    void aWonDisputeMovesFromOpenToWon() {
        Dispute dispute = Disputes.on(TopUps.funded(Customers.withOpenWallet(), "100.00"));

        Disputes.deliver(dispute.opened());
        assertGrown(
                after -> {
                    assertThat(after.disputesSince(before, "open", INR))
                            .isEqualTo(Total.of("100.00", 1));
                    assertThat(after.disputesSince(before, "won", INR)).isEqualTo(Total.NONE);
                });

        String won = dispute.closed("won");
        Disputes.deliver(won);
        Disputes.deliver(won);
        assertGrown(
                after -> {
                    assertThat(after.disputesSince(before, "open", INR)).isEqualTo(Total.NONE);
                    assertThat(after.disputesSince(before, "won", INR))
                            .isEqualTo(Total.of("100.00", 1));
                    assertThat(after.disputesSince(before, "lost", INR)).isEqualTo(Total.NONE);
                });
    }

    @Test
    void aLostDisputeMovesFromOpenToLost() {
        Dispute dispute = Disputes.on(TopUps.funded(Customers.withOpenWallet(), "170.00"));

        Disputes.deliver(dispute.opened());
        Disputes.deliver(dispute.closed("lost"));

        assertGrown(
                after -> {
                    assertThat(after.disputesSince(before, "open", INR)).isEqualTo(Total.NONE);
                    assertThat(after.disputesSince(before, "lost", INR))
                            .isEqualTo(Total.of("170.00", 1));
                    assertThat(after.disputesSince(before, "won", INR)).isEqualTo(Total.NONE);
                });
    }

    /**
     * Stripe can reverse a loss (S-22.5): LOST, then WON. The dispute is one row that only moves up
     * the rank, so it ends WON, counted once.
     */
    @Test
    void aLateWinOutranksTheLoss() {
        Dispute dispute = Disputes.on(TopUps.funded(Customers.withOpenWallet(), "155.00"));

        Disputes.deliver(dispute.opened());
        Disputes.deliver(dispute.closed("lost"));
        assertGrown(
                after ->
                        assertThat(after.disputesSince(before, "lost", INR))
                                .isEqualTo(Total.of("155.00", 1)));

        Disputes.deliver(dispute.closed("won"));
        assertGrown(
                after -> {
                    assertThat(after.disputesSince(before, "lost", INR)).isEqualTo(Total.NONE);
                    assertThat(after.disputesSince(before, "won", INR))
                            .isEqualTo(Total.of("155.00", 1));
                    assertThat(after.disputesSince(before, "open", INR)).isEqualTo(Total.NONE);
                });
    }

    /**
     * Only the admin role reads it. A Customer and ops (beside admin, not below it) are refused the
     * same way; no token at all is a 401.
     */
    @Test
    void onlyAnAdminReadsTheSummary() {
        Customer customer = Customers.withOpenWallet();

        assertThat(AdminSummary.get(admin, "").status()).isEqualTo(200);
        for (String refused : new String[] {customer.token(), Staff.ops()}) {
            Http.Response response = AdminSummary.get(refused, "");
            assertThat(response.status()).isEqualTo(403);
            assertThat(response.body().get("code").asString()).isEqualTo("REPORTING_ADMIN_ONLY");
        }
        assertThat(AdminSummary.get(null, "").status()).isEqualTo(401);
    }

    /** Waits until the growth shows, then checks it still holds once nothing more flows in. */
    private void assertGrown(Consumer<Snapshot> grown) {
        await().atMost(AdminSummary.PROJECTED)
                .pollInterval(Duration.ofSeconds(1))
                .untilAsserted(() -> grown.accept(AdminSummary.read(admin)));
        grown.accept(AdminSummary.quiet(admin));
    }

    private void assertNoDisputeMoved(Snapshot after) {
        for (String status : new String[] {"open", "won", "lost"}) {
            assertThat(after.disputesSince(before, status, INR)).as(status).isEqualTo(Total.NONE);
        }
    }
}
