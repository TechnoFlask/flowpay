package io.github.technoflask.flowpay.payment.topup.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.contracts.events.payment.TopUpRefunded;
import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.topup.domain.ManualSettlement;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

/** What a Top-up's moves leave in the outbox: one event when its refund succeeds, and no other. */
@SpringBootTest
class AdvanceTopUpEventsTest {

    private static final String REFUND = "re_1";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
    }

    @Autowired private AdvanceTopUp advance;
    @Autowired private TopUpRepository topUps;
    @Autowired private DSLContext dsl;
    @Autowired private JsonMapper jsonMapper;

    @Test
    void aRefundThatSucceededIsPublishedOnceHoweverOftenItIsRecorded() {
        TopUp topUp = topUp(TopUpState.PAID);

        advance.refunding(topUp.id(), "WALLET_NOT_OPEN");
        assertThat(events(topUp)).isEmpty();
        advance.refunded(topUp.id(), REFUND);
        advance.refunded(topUp.id(), REFUND);

        List<Record> events = events(topUp);
        assertThat(events).hasSize(1);
        Record event = events.getFirst();
        assertThat(event.get("type", String.class)).isEqualTo(TopUpRefunded.TYPE);
        assertThat("flowpay.payment." + event.get("aggregate_type", String.class))
                .isEqualTo(TopUpRefunded.TOPIC);
        assertThat(event.get("event_version", Integer.class)).isEqualTo(TopUpRefunded.VERSION);
        assertThat(jsonMapper.readTree(event.get("payload", String.class)))
                .isEqualTo(
                        jsonMapper.readTree(
                                """
                                {"topUpId":"%s","customerId":"%s","amount":"500.00","currency":"INR"}
                                """
                                        .formatted(topUp.id(), topUp.customerId())));
    }

    @Test
    void aRefundThatFailedOrWasPaidByHandPublishesNothing() {
        TopUp failed = topUp(TopUpState.REFUNDING);
        advance.refundFailed(failed.id(), REFUND);

        TopUp byHand = topUp(TopUpState.REFUND_NEEDS_ATTENTION);
        advance.refundedManually(byHand.id(), new ManualSettlement(UUID.randomUUID(), "UTR-1"));

        assertThat(events(failed)).isEmpty();
        assertThat(events(byHand)).isEmpty();
    }

    @Test
    void aRefusedMovePublishesNothing() {
        TopUp funded = topUp(TopUpState.FUNDED);

        assertThatThrownBy(() -> advance.refunded(funded.id(), REFUND))
                .isInstanceOf(TopUpStateConflictException.class);

        assertThat(events(funded)).isEmpty();
    }

    private List<Record> events(TopUp topUp) {
        return dsl.select().from("outbox").where("aggregate_id = ?", topUp.id()).fetch();
    }

    private TopUp topUp(TopUpState state) {
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        UUID id = UUID.randomUUID();
        TopUp topUp =
                new TopUp(
                        id,
                        UUID.randomUUID(),
                        "key-" + id,
                        new Money(new BigDecimal("500.00"), Currency.INR),
                        state,
                        state.name().startsWith("REFUND") ? "WALLET_NOT_OPEN" : null,
                        "pi_" + id.toString().replace("-", ""),
                        null,
                        now,
                        now);
        topUps.insertIfKeyIsNew(topUp);
        return topUp;
    }
}
