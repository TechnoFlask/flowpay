package io.github.technoflask.flowpay.wallet.activity.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import io.github.technoflask.flowpay.platform.testing.TestTokens;
import io.github.technoflask.flowpay.wallet.MutableClock;
import io.github.technoflask.flowpay.wallet.TestFundings;
import io.github.technoflask.flowpay.wallet.TestHttp;
import io.github.technoflask.flowpay.wallet.TestHttp.Response;
import io.github.technoflask.flowpay.wallet.TestMoney;
import io.github.technoflask.flowpay.wallet.TestWallets;
import io.github.technoflask.flowpay.wallet.activity.domain.ActivityPosition;
import io.github.technoflask.flowpay.wallet.dispute.usecase.HoldForDispute;
import io.github.technoflask.flowpay.wallet.dispute.usecase.ResolveDisputeHold;
import io.github.technoflask.flowpay.wallet.funding.domain.Funding;
import io.github.technoflask.flowpay.wallet.funding.usecase.CancelFunding;
import io.github.technoflask.flowpay.wallet.funding.usecase.FundWallet;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferNote;
import io.github.technoflask.flowpay.wallet.transfer.usecase.SendTransfer;
import io.github.technoflask.flowpay.wallet.wallet.domain.Wallet;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import io.github.technoflask.flowpay.wallet.wallet.usecase.ProvisionWallet;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * #38 over HTTP: a Customer's Activity lists Funding and Transfers sent and received, newest first,
 * a cursor page at a time with a stable order even within one instant, and never shows them another
 * Customer's Declined Transfer.
 *
 * <p>The clock stands still unless a test moves it, so movements share an instant unless it does.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(MutableClock.Config.class)
class ActivityAcceptanceTest {

    private static final String ACTIVITY = "/v1/wallets/me/activity";
    private static final TestTokens tokens = new TestTokens();

    @DynamicPropertySource
    static void infrastructure(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "wallet");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", tokens::issuer);
    }

    @LocalServerPort private int port;
    @Autowired private ProvisionWallet provision;
    @Autowired private TestFundings testFundings;
    @Autowired private FundWallet fundWallet;
    @Autowired private CancelFunding cancelFunding;
    @Autowired private SendTransfer sendTransfer;
    @Autowired private HoldForDispute holdForDispute;
    @Autowired private ResolveDisputeHold resolveDisputeHold;
    @Autowired private TransactionTemplate tx;
    @Autowired private MutableClock clock;
    @Autowired private ObjectMapper json;

    private RestClient http;
    private Wallet asha;
    private Wallet ravi;

    @BeforeEach
    void setUp() {
        clock.reset();
        http = RestClient.create("http://localhost:" + port);
        asha = TestWallets.provision(provision, tx);
        ravi = TestWallets.provision(provision, tx);
    }

    @Test
    void listsEveryKindOfMovementNewestFirstFromTheCallersSide() {
        fund(asha, "1000");
        clock.advance(Duration.ofSeconds(1));
        UUID sent = send(asha, ravi, "250", "dinner");
        clock.advance(Duration.ofSeconds(1));
        UUID received = send(ravi, asha, "40", null);
        clock.advance(Duration.ofSeconds(1));
        TestWallets.setStatus(ravi.id(), WalletStatus.FROZEN);
        UUID declined = send(asha, ravi, "10", null);

        Response response = activity(asha, "");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.headers().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
        JsonNode page = json.readTree(response.body());
        JsonNode items = page.get("items");
        assertThat(ids(items)).hasSize(4).startsWith(declined, received, sent);
        assertThat(page.get("nextCursor").isNull()).isTrue();

        JsonNode refused = items.get(0);
        assertThat(refused.get("kind").asString()).isEqualTo("TRANSFER");
        assertThat(refused.get("direction").asString()).isEqualTo("OUT");
        assertThat(refused.get("status").asString()).isEqualTo("DECLINED");
        // The sender's words for it, never the recipient's precise reason (frozen).
        assertThat(refused.get("declineReason").asString())
                .isEqualTo("WALLET_RECIPIENT_CANNOT_RECEIVE");
        assertThat(refused.get("counterpartyHandle").asString()).isEqualTo(ravi.handle().value());

        JsonNode in = items.get(1);
        assertThat(in.get("direction").asString()).isEqualTo("IN");
        assertThat(in.get("counterpartyHandle").asString()).isEqualTo(ravi.handle().value());
        assertThat(in.get("amount").get("amount").asString()).isEqualTo("40.00");

        JsonNode out = items.get(2);
        assertThat(out.get("direction").asString()).isEqualTo("OUT");
        assertThat(out.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(out.get("declineReason").isNull()).isTrue();
        assertThat(out.get("amount").get("amount").asString()).isEqualTo("250.00");
        assertThat(out.get("amount").get("currency").asString()).isEqualTo("INR");
        // The detail has the note; the list does not.
        assertThat(out.has("note")).isFalse();

        JsonNode funding = items.get(3);
        assertThat(funding.get("kind").asString()).isEqualTo("FUNDING");
        assertThat(funding.get("direction").asString()).isEqualTo("IN");
        assertThat(funding.get("counterpartyHandle").isNull()).isTrue();
        assertThat(funding.get("amount").get("amount").asString()).isEqualTo("1000.00");
    }

    /** Acceptance criterion: a Customer never sees another Customer's Declined Transfers. */
    @Test
    void aRecipientNeverSeesATransferDeclinedToThem() {
        fund(asha, "1000");
        TestWallets.setStatus(ravi.id(), WalletStatus.FROZEN);
        UUID declined = send(asha, ravi, "10", null);

        assertThat(ids(items(activity(asha, "")))).contains(declined);
        assertThat(ids(items(activity(ravi, "")))).isEmpty();
        // The same rule as the Transfer's own endpoint (the VIEW_TRANSFER policy): they can't
        // drift.
        assertThat(transfer(ravi, declined).status()).isEqualTo(404);
    }

    @Test
    void listsADeclinedFundingWithItsOwnReason() {
        testFundings.declined(asha, "50000.01");

        JsonNode item = items(activity(asha, "")).get(0);

        assertThat(item.get("kind").asString()).isEqualTo("FUNDING");
        assertThat(item.get("status").asString()).isEqualTo("DECLINED");
        assertThat(item.get("declineReason").asString())
                .isEqualTo("WALLET_FUNDING_MAXIMUM_EXCEEDED");
    }

    /**
     * Acceptance criterion: the order is stable when movements share an instant. Here all of them
     * do, so the pages are ordered by ID alone, and walking them shows each item exactly once.
     */
    @Test
    void pagesThroughMovementsOfOneInstantWithoutGapsOrRepeats() {
        fund(asha, "1000");
        for (int i = 0; i < 4; i++) {
            send(asha, ravi, "10", null);
        }

        List<JsonNode> seen = new ArrayList<>();
        List<Integer> pageSizes = new ArrayList<>();
        String cursor = null;
        do {
            JsonNode page =
                    json.readTree(
                            activity(asha, "?limit=2" + (cursor == null ? "" : "&cursor=" + cursor))
                                    .body());
            page.get("items").forEach(seen::add);
            pageSizes.add(page.get("items").size());
            cursor = page.get("nextCursor").isNull() ? null : page.get("nextCursor").asString();
        } while (cursor != null);

        assertThat(pageSizes).containsExactly(2, 2, 1);
        assertThat(seen.stream().map(item -> item.get("occurredAt").asString()).distinct())
                .hasSize(1);
        List<UUID> ids =
                seen.stream().map(item -> UUID.fromString(item.get("id").asString())).toList();
        assertThat(ids)
                .doesNotHaveDuplicates()
                .isSortedAccordingTo(ActivityPosition.UUID_ORDER.reversed());
    }

    @Test
    void aMovementThatArrivesWhileScrollingDoesNotShiftTheNextPage() {
        fund(asha, "1000");
        clock.advance(Duration.ofSeconds(1));
        UUID older = send(asha, ravi, "10", null);
        clock.advance(Duration.ofSeconds(1));
        send(asha, ravi, "20", null);
        JsonNode first = json.readTree(activity(asha, "?limit=2").body());
        String cursor = first.get("nextCursor").asString();

        clock.advance(Duration.ofSeconds(1));
        send(asha, ravi, "30", null);
        JsonNode second = json.readTree(activity(asha, "?limit=2&cursor=" + cursor).body());

        // Page 1 ended at the 10; the 30 arrived above it, so page 2 is just what is older.
        assertThat(ids(first.get("items"))).endsWith(older);
        assertThat(ids(second.get("items"))).hasSize(1);
        assertThat(second.get("items").get(0).get("kind").asString()).isEqualTo("FUNDING");
        assertThat(second.get("nextCursor").isNull()).isTrue();
    }

    @Test
    void aPageHoldsTenByDefault() {
        fund(asha, "1000");
        for (int i = 0; i < 10; i++) {
            send(asha, ravi, "1", null);
        }

        JsonNode page = json.readTree(activity(asha, "").body());

        assertThat(page.get("items").size()).isEqualTo(10);
        assertThat(page.get("nextCursor").isNull()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({
        "?cursor=nonsense, cursor",
        "?cursor=, cursor",
        // A year Postgres can't store: refused as a bad cursor, never a 500 from the database.
        "?cursor=Kzk5OTk5OS0xMi0zMVQyMzo1OTo1OVp8MDE5YTdjMWUtMDAwMC03MDAwLTgwMDAtMDAwMDAwMDAwMDAx, cursor",
        "?limit=0, limit",
        "?limit=51, limit",
        "?include=everything, include",
        "?month=2026-13, month",
        "?month=march, month",
        "?month=%2B999999999-01, month"
    })
    void aBadCursorOrLimitIsAValidationProblem(String query, String parameter) {
        Response response = activity(asha, query);

        assertThat(response.status()).isEqualTo(422);
        assertThat(response.headers().getContentType())
                .isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
        JsonNode problem = json.readTree(response.body());
        assertThat(problem.get("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(problem.get("errors").get(0).get("parameter").asString()).isEqualTo(parameter);
    }

    /**
     * S-18.11: a top-up shows the moment it is opened, at that instant, and keeps its place when it
     * settles, so a cursor the app already holds never skips or repeats it.
     */
    @Test
    void aPendingFundingShowsAtOnceAndKeepsItsPlaceWhenItSettles() {
        fund(ravi, "100");
        Funding pending = testFundings.open(asha, "500");
        clock.advance(Duration.ofMinutes(1));
        UUID received = send(ravi, asha, "10", null);

        JsonNode before = items(activity(asha, ""));
        assertThat(ids(before)).containsExactly(received, pending.id());
        assertThat(before.get(1).get("status").asString()).isEqualTo("PENDING");
        assertThat(before.get(1).get("declineReason").isNull()).isTrue();

        clock.advance(Duration.ofMinutes(1));
        fundWallet.fund(pending.id());

        JsonNode after = items(activity(asha, ""));
        assertThat(ids(after)).containsExactly(received, pending.id());
        assertThat(after.get(1).get("status").asString()).isEqualTo("COMPLETED");
        assertThat(after.get(1).get("occurredAt")).isEqualTo(before.get(1).get("occurredAt"));
    }

    /**
     * A won dispute: the hold goes OUT and stays at the instant it was held, its status following
     * the dispute; the release comes back IN when it happened. Both name the disputed top-up.
     */
    @Test
    void aWonDisputeShowsTheHoldThenTheMoneyComingBack() {
        Funding topUp = testFundings.topUp(asha, "500");
        clock.advance(Duration.ofMinutes(1));
        holdForDispute.hold("du_won_" + topUp.id(), topUp.id(), TestMoney.inr("300"));

        JsonNode held = items(activity(asha, ""));
        assertThat(held).hasSize(2);
        JsonNode hold = held.get(0);
        assertThat(hold.get("kind").asString()).isEqualTo("DISPUTE_HOLD");
        assertThat(hold.get("direction").asString()).isEqualTo("OUT");
        assertThat(hold.get("status").asString()).isEqualTo("HELD");
        assertThat(hold.get("amount").get("amount").asString()).isEqualTo("300.00");
        assertThat(hold.get("fundingId").asString()).isEqualTo(topUp.id().toString());
        assertThat(held.get(1).get("fundingId").isNull()).isTrue();

        clock.advance(Duration.ofMinutes(1));
        resolveDisputeHold.release("du_won_" + topUp.id());

        JsonNode after = items(activity(asha, ""));
        assertThat(after).hasSize(3);
        JsonNode back = after.get(0);
        assertThat(back.get("kind").asString()).isEqualTo("DISPUTE_HOLD");
        assertThat(back.get("direction").asString()).isEqualTo("IN");
        assertThat(back.get("status").asString()).isEqualTo("COMPLETED");
        assertThat(back.get("amount").get("amount").asString()).isEqualTo("300.00");
        assertThat(back.get("fundingId").asString()).isEqualTo(topUp.id().toString());
        assertThat(after.get(1).get("id")).isEqualTo(hold.get("id"));
        assertThat(after.get(1).get("status").asString()).isEqualTo("RELEASED");
        assertThat(after.get(1).get("occurredAt")).isEqualTo(hold.get("occurredAt"));
    }

    /**
     * A lost dispute adds no item: the money left the Main Balance at the hold, which now says
     * LOST. A hold of nothing (the Customer had spent it) moved nothing and is not listed.
     */
    @Test
    void aLostDisputeMarksItsHoldAndAZeroHoldIsNotListed() {
        Funding lost = testFundings.topUp(asha, "500");
        clock.advance(Duration.ofMinutes(1));
        holdForDispute.hold("du_lost_" + lost.id(), lost.id(), TestMoney.inr("500"));
        clock.advance(Duration.ofMinutes(1));
        resolveDisputeHold.forfeit("du_lost_" + lost.id());
        Funding spent = testFundings.topUp(asha, "100");
        send(asha, ravi, "100", null);
        holdForDispute.hold("du_spent_" + spent.id(), spent.id(), TestMoney.inr("100"));

        JsonNode items = items(activity(asha, ""));

        List<JsonNode> holds = new java.util.ArrayList<>();
        items.forEach(
                item -> {
                    if (item.get("kind").asString().equals("DISPUTE_HOLD")) {
                        holds.add(item);
                    }
                });
        assertThat(holds).singleElement();
        assertThat(holds.getFirst().get("direction").asString()).isEqualTo("OUT");
        assertThat(holds.getFirst().get("status").asString()).isEqualTo("LOST");
        assertThat(holds.getFirst().get("fundingId").asString()).isEqualTo(lost.id().toString());
    }

    /** Acceptance criterion 4: an abandoned top-up is listed only when asked for. */
    @Test
    void aCancelledFundingIsHiddenUnlessAskedFor() {
        UUID cancelled = testFundings.open(asha, "500").id();
        cancelFunding.cancel(cancelled);
        UUID declined = testFundings.declined(asha, "50000.01").id();

        assertThat(ids(items(activity(asha, "")))).containsExactly(declined);

        JsonNode all = items(activity(asha, "?include=cancelled"));
        assertThat(ids(all)).containsExactlyInAnyOrder(declined, cancelled);
        JsonNode shown = ids(all).get(0).equals(cancelled) ? all.get(0) : all.get(1);
        assertThat(shown.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(shown.get("declineReason").isNull()).isTrue();
    }

    /** The month starts at midnight in India: 18:30 UTC on the day before. */
    @Test
    void aMonthListsOnlyItsOwnMovements() {
        moveClockTo("2026-01-31T18:29:59.999999Z");
        fund(asha, "1000");
        UUID lastOfJanuary = send(asha, ravi, "1", null);
        moveClockTo("2026-01-31T18:30:00Z");
        UUID firstOfFebruary = send(asha, ravi, "2", null);
        moveClockTo("2026-02-28T18:29:59.999999Z");
        UUID lastOfFebruary = send(asha, ravi, "3", null);
        moveClockTo("2026-02-28T18:30:00Z");
        UUID firstOfMarch = send(asha, ravi, "4", null);

        assertThat(ids(items(activity(asha, "?month=2026-01")))).hasSize(2).contains(lastOfJanuary);
        assertThat(ids(items(activity(asha, "?month=2026-02"))))
                .containsExactly(lastOfFebruary, firstOfFebruary);
        assertThat(ids(items(activity(asha, "?month=2026-03")))).containsExactly(firstOfMarch);
        assertThat(ids(items(activity(asha, "?month=2025-12")))).isEmpty();
    }

    /** A dispute hold and its release are two movements, each in the month it happened. */
    @Test
    void everyKindOfMovementKeepsToItsMonth() {
        moveClockTo("2026-01-15T12:00:00Z");
        Funding topUp = testFundings.topUp(asha, "500");
        String dispute = "du_month_" + topUp.id();
        holdForDispute.hold(dispute, topUp.id(), TestMoney.inr("300"));
        moveClockTo("2026-02-15T12:00:00Z");
        resolveDisputeHold.release(dispute);
        UUID received = sendAfterFunding(ravi, asha);

        assertThat(items(activity(asha, "?month=2026-01"))).hasSize(2);
        assertThat(ids(items(activity(asha, "?month=2026-02")))).hasSize(2).contains(received);
    }

    /**
     * Two sources page together and both have older movements: a month that is exactly one page
     * long ends there, and one that is longer ends at its first day.
     */
    @Test
    void pagingAMonthEndsWithTheMonth() {
        moveClockTo("2026-01-15T12:00:00Z");
        fund(asha, "1000");
        send(asha, ravi, "1", null);
        moveClockTo("2026-02-15T12:00:00Z");
        List<UUID> february = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            clock.advance(Duration.ofSeconds(1));
            february.addFirst(
                    i % 2 == 0 ? send(asha, ravi, "10", null) : send(ravi, asha, "1", null));
        }
        clock.advance(Duration.ofDays(28));
        send(asha, ravi, "1", null);

        JsonNode whole = json.readTree(activity(asha, "?month=2026-02&limit=4").body());
        assertThat(ids(whole.get("items"))).isEqualTo(february);
        assertThat(whole.get("nextCursor").isNull()).isTrue();

        JsonNode first = json.readTree(activity(asha, "?month=2026-02&limit=3").body());
        assertThat(ids(first.get("items"))).isEqualTo(february.subList(0, 3));
        String cursor = first.get("nextCursor").asString();
        JsonNode second =
                json.readTree(activity(asha, "?month=2026-02&limit=3&cursor=" + cursor).body());
        assertThat(ids(second.get("items"))).isEqualTo(february.subList(3, 4));
        assertThat(second.get("nextCursor").isNull()).isTrue();
    }

    /** A cursor from another month never brings that month's movements along. */
    @Test
    void aCursorFromAnotherMonthStaysInsideTheMonthAskedFor() {
        moveClockTo("2026-01-15T12:00:00Z");
        fund(asha, "1000");
        moveClockTo("2026-02-15T12:00:00Z");
        send(asha, ravi, "1", null);
        clock.advance(Duration.ofSeconds(1));
        send(asha, ravi, "2", null);
        String inFebruary =
                json.readTree(activity(asha, "?month=2026-02&limit=1").body())
                        .get("nextCursor")
                        .asString();

        assertThat(items(activity(asha, "?month=2026-01&cursor=" + inFebruary))).hasSize(1);
        assertThat(items(activity(asha, "?month=2026-03&cursor=" + inFebruary))).isEmpty();
    }

    @Test
    void aCustomerWithoutAWalletIsToldToWait() {
        Response response =
                http.get()
                        .uri(ACTIVITY)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                "Bearer " + tokens.token(UUID.randomUUID()))
                        .exchange(TestHttp::read);

        assertThat(response.status()).isEqualTo(409);
        assertThat(json.readTree(response.body()).get("code").asString())
                .isEqualTo("WALLET_NOT_PROVISIONED");
    }

    private void moveClockTo(String instant) {
        clock.advance(Duration.between(clock.instant(), Instant.parse(instant)));
    }

    private UUID sendAfterFunding(Wallet from, Wallet to) {
        fund(from, "100");
        return send(from, to, "50", null);
    }

    private void fund(Wallet wallet, String amount) {
        testFundings.fund(wallet, amount);
    }

    private UUID send(Wallet from, Wallet to, String amount, String note) {
        return sendTransfer
                .send(
                        from.customerId(),
                        to.handle(),
                        TestMoney.inr(amount),
                        note == null ? null : new TransferNote(note))
                .transfer()
                .id();
    }

    private Response activity(Wallet caller, String query) {
        return http.get()
                .uri(ACTIVITY + query)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(caller.customerId()))
                .exchange(TestHttp::read);
    }

    private Response transfer(Wallet caller, UUID id) {
        return http.get()
                .uri("/v1/transfers/" + id)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokens.token(caller.customerId()))
                .exchange(TestHttp::read);
    }

    private JsonNode items(Response response) {
        assertThat(response.status()).isEqualTo(200);
        return json.readTree(response.body()).get("items");
    }

    private static List<UUID> ids(JsonNode items) {
        List<UUID> ids = new ArrayList<>();
        items.forEach(item -> ids.add(UUID.fromString(item.get("id").asString())));
        return ids;
    }
}
