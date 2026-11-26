package io.github.technoflask.flowpay.payment.dispute.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.jooq.impl.DSL.field;

import io.github.technoflask.flowpay.contracts.events.payment.DisputeLost;
import io.github.technoflask.flowpay.contracts.events.payment.DisputeOpened;
import io.github.technoflask.flowpay.contracts.events.payment.DisputeWon;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeNews;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.Record;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What each dispute write leaves in the outbox (issue #65): one event per status that has one,
 * written with the status, and nothing for a write that changes no status.
 */
@SpringBootTest
class AdvanceDisputeEventsTest {

    private static final Instant OPENED = Instant.parse("2026-11-20T09:00:00Z");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
    }

    @Autowired private AdvanceDispute advance;
    @Autowired private TopUpRepository topUps;
    @Autowired private DSLContext dsl;
    @Autowired private JsonMapper jsonMapper;

    private TopUp topUp;

    @BeforeEach
    void setUp() {
        topUp = fundedTopUp();
    }

    @Test
    void anOpenedDisputePublishesOpenedKeyedByItsTopUp() {
        DisputeNews news = news(DisputeStatus.OPEN);

        advance.record(news);

        List<Record> events = events();
        assertThat(events).hasSize(1);
        Record event = events.getFirst();
        assertThat(event.get("type", String.class)).isEqualTo(DisputeOpened.TYPE);
        assertThat(event.get("aggregate_type", String.class)).isEqualTo("dispute");
        assertThat(event.get("aggregate_id", UUID.class)).isEqualTo(topUp.id());
        assertThat(event.get("event_version", Integer.class)).isEqualTo(DisputeOpened.VERSION);
        // Only the dispute id and its amount: no Top-up, Funding or Customer.
        assertThat(payload(event))
                .isEqualTo(
                        jsonMapper.readTree(
                                """
                                {"disputeId":"%s","amount":"300.00","currency":"INR"}
                                """
                                        .formatted(news.disputeId())));
    }

    @Test
    void recordingTheSameDisputeAgainPublishesNothingMore() {
        DisputeNews news = news(DisputeStatus.OPEN);

        advance.record(news);
        advance.record(news);

        assertThat(types()).containsExactly(DisputeOpened.TYPE);
    }

    @Test
    void anInquiryPublishesNothingUntilItIsOpened() {
        DisputeNews news = news(DisputeStatus.INQUIRY);

        advance.record(news);
        assertThat(types()).isEmpty();

        advance.move(news.disputeId(), DisputeStatus.OPEN);
        assertThat(types()).containsExactly(DisputeOpened.TYPE);
    }

    @Test
    void aDroppedInquiryPublishesNothing() {
        DisputeNews news = news(DisputeStatus.INQUIRY);

        advance.record(news);
        advance.move(news.disputeId(), DisputeStatus.DROPPED);

        assertThat(types()).isEmpty();
    }

    @Test
    void aDisputeFirstSeenWonPublishesWonOnly() {
        advance.record(news(DisputeStatus.WON));

        assertThat(types()).containsExactly(DisputeWon.TYPE);
    }

    @Test
    void aDisputeFirstSeenDroppedPublishesNothing() {
        advance.record(news(DisputeStatus.DROPPED));

        assertThat(types()).isEmpty();
    }

    /** A first-seen LOST is recorded OPEN; it becomes LOST only when its forfeit has run. */
    @Test
    void aDisputeFirstSeenLostPublishesOpenedThenLost() {
        DisputeNews news = news(DisputeStatus.LOST);

        advance.record(news);
        advance.move(news.disputeId(), DisputeStatus.LOST);

        assertThat(types()).containsExactly(DisputeOpened.TYPE, DisputeLost.TYPE);
    }

    @Test
    void aLateWinPublishesWonAfterLost() {
        DisputeNews news = news(DisputeStatus.OPEN);

        advance.record(news);
        advance.move(news.disputeId(), DisputeStatus.LOST);
        advance.move(news.disputeId(), DisputeStatus.WON);

        assertThat(types()).containsExactly(DisputeOpened.TYPE, DisputeLost.TYPE, DisputeWon.TYPE);
    }

    /** A retried activity, or a run that lost a race, finds the status there already. */
    @Test
    void movingToTheStatusItAlreadyHasPublishesNothingMore() {
        DisputeNews news = news(DisputeStatus.OPEN);

        advance.record(news);
        advance.move(news.disputeId(), DisputeStatus.WON);
        advance.move(news.disputeId(), DisputeStatus.WON);

        assertThat(types()).containsExactly(DisputeOpened.TYPE, DisputeWon.TYPE);
    }

    @Test
    void aRefusedMovePublishesNothing() {
        DisputeNews news = news(DisputeStatus.OPEN);
        advance.record(news);

        assertThatThrownBy(() -> advance.move(news.disputeId(), DisputeStatus.INQUIRY))
                .isInstanceOf(DisputeConflictException.class);

        assertThat(types()).containsExactly(DisputeOpened.TYPE);
    }

    /** This test's events: each test disputes its own Top-up, the outbox key. */
    private List<Record> events() {
        return dsl.select()
                .from("outbox")
                .where("aggregate_id = ?", topUp.id())
                .orderBy(field("occurred_at"))
                .fetch();
    }

    /** The types in the order they were written: each write is its own transaction. */
    private List<String> types() {
        return events().stream().map(event -> event.get("type", String.class)).toList();
    }

    private JsonNode payload(Record event) {
        return jsonMapper.readTree(event.get("payload", String.class));
    }

    private DisputeNews news(DisputeStatus status) {
        return new DisputeNews(
                "du_" + UUID.randomUUID().toString().replace("-", ""),
                topUp.paymentIntentId(),
                topUp.id(),
                new Money(new BigDecimal("300.00"), Currency.INR),
                "fraudulent",
                null,
                status,
                OPENED);
    }

    private TopUp fundedTopUp() {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID id = UUID.randomUUID();
        TopUp funded =
                new TopUp(
                        id,
                        UUID.randomUUID(),
                        "key-" + id,
                        new Money(new BigDecimal("500.00"), Currency.INR),
                        TopUpState.FUNDED,
                        null,
                        "pi_" + id.toString().replace("-", ""),
                        null,
                        now,
                        now);
        topUps.insertIfKeyIsNew(funded);
        return funded;
    }
}
