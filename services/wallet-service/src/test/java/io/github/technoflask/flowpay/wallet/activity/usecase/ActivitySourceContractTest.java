package io.github.technoflask.flowpay.wallet.activity.usecase;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.wallet.MutableClock;
import io.github.technoflask.flowpay.wallet.TestCallers;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestMoney;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityFilter;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityItem;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivitySource;
import io.github.technoflask.flowpay.wallet.dispute.usecase.HoldForDispute;
import io.github.technoflask.flowpay.wallet.dispute.usecase.ResolveDisputeHold;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.transfer.usecase.SendTransfer;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The {@link ActivitySource} contract, held by every implementation Spring finds, so a new source
 * (Pots in M3) is checked without a test of its own: newest first in {@link
 * ActivityPosition#NEWEST_FIRST} order, at most {@code limit}, strictly after the cursor, and
 * paging through it gives the whole list once. The Wallet has every kind of movement, some sharing
 * an instant, so ties cross page boundaries.
 */
@SpringBootTest
@Import(MutableClock.Config.class)
class ActivitySourceContractTest {

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
    }

    @Autowired private List<ActivitySource> sources;
    @Autowired private ProvisionWallet provision;
    @Autowired private TestFundings testFundings;
    @Autowired private SendTransfer sendTransfer;
    @Autowired private HoldForDispute holdForDispute;
    @Autowired private ResolveDisputeHold resolveDisputeHold;
    @Autowired private TransactionTemplate tx;
    @Autowired private MutableClock clock;

    private Wallet asha;

    @BeforeEach
    void setUp() {
        clock.reset();
        asha = TestWallets.provision(provision, tx);
        Wallet ravi = TestWallets.provision(provision, tx);
        testFundings.fund(asha, "1000");
        testFundings.fund(ravi, "1000");
        testFundings.declined(asha, "200000"); // over the Funding Maximum: Declined
        // Dispute holds at one instant: held, won (two items), lost; the release shares it too.
        for (String outcome : List.of("held", "won", "lost", "won2")) {
            Funding topUp = testFundings.topUp(asha, "100");
            String disputeId = "du_" + outcome + "_" + topUp.id();
            holdForDispute.hold(disputeId, topUp.id(), TestMoney.inr("50"));
            if (outcome.startsWith("won")) {
                resolveDisputeHold.release(disputeId);
            } else if (outcome.equals("lost")) {
                resolveDisputeHold.forfeit(disputeId);
            }
        }
        for (int i = 0; i < 3; i++) {
            send(asha, ravi, "10");
            send(ravi, asha, "5");
        }
        clock.advance(Duration.ofSeconds(1));
        send(asha, ravi, "5000"); // more than the Main Balance: Declined
        send(ravi, asha, "7");
        TestWallets.setStatus(asha.id(), WalletStatus.FROZEN);
        send(ravi, asha, "8"); // to a frozen Wallet: Declined, never shown to asha
        TestCallers.signIn(asha.customerId()); // the sources ask the policy about each Transfer
    }

    @AfterEach
    void signOut() {
        TestCallers.signOut();
    }

    @Test
    void everySourceReturnsItsItemsNewestFirst() {
        assertThat(sources).hasSizeGreaterThanOrEqualTo(4);
        for (ActivitySource source : sources) {
            List<ActivityItem> all = source.page(asha.id(), ActivityFilter.DEFAULT, null, 100);

            assertThat(all).as(name(source)).isNotEmpty();
            assertThat(all.stream().map(ActivityItem::position).toList())
                    .as(name(source))
                    .isSortedAccordingTo(ActivityPosition.NEWEST_FIRST)
                    .doesNotHaveDuplicates();
        }
    }

    @Test
    void pagingThroughEverySourceGivesTheWholeListOnce() {
        for (ActivitySource source : sources) {
            List<ActivityItem> all = source.page(asha.id(), ActivityFilter.DEFAULT, null, 100);

            for (int limit = 1; limit <= 3; limit++) {
                List<ActivityItem> walked = new ArrayList<>();
                ActivityPosition before = null;
                List<ActivityItem> page;
                do {
                    page = source.page(asha.id(), ActivityFilter.DEFAULT, before, limit);
                    assertThat(page).as(name(source)).hasSizeLessThanOrEqualTo(limit);
                    for (ActivityItem item : page) {
                        if (before != null) {
                            assertThat(
                                            ActivityPosition.NEWEST_FIRST.compare(
                                                    item.position(), before))
                                    .as(name(source) + ": strictly after the cursor")
                                    .isPositive();
                        }
                    }
                    walked.addAll(page);
                    before = page.isEmpty() ? null : page.getLast().position();
                } while (page.size() == limit);

                assertThat(walked).as(name(source) + " by " + limit).isEqualTo(all);
            }
        }
    }

    /** A Wallet's received Transfers never include a Declined one, whatever the source. */
    @Test
    void noSourceShowsTheWalletADeclinedTransferItReceived() {
        for (ActivitySource source : sources) {
            assertThat(source.page(asha.id(), ActivityFilter.DEFAULT, null, 100))
                    .as(name(source))
                    .noneMatch(
                            item ->
                                    item.kind() == ActivityItem.Kind.TRANSFER
                                            && item.direction() == ActivityItem.Direction.IN
                                            && item.status()
                                                    == ActivityItem.MovementStatus.DECLINED);
        }
    }

    private void send(Wallet from, Wallet to, String amount) {
        sendTransfer.send(from.customerId(), to.handle(), TestMoney.inr(amount), null);
    }

    private static String name(ActivitySource source) {
        return source.getClass().getSimpleName();
    }
}
