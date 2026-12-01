package io.github.technoflask.flowpay.reporting.flow.api;

import static io.github.technoflask.flowpay.reporting.Events.WALLET_TOPIC;
import static io.github.technoflask.flowpay.reporting.jooq.Tables.FLOW_FACT;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.reporting.Events;
import io.github.technoflask.flowpay.reporting.TestKafka;
import io.github.technoflask.flowpay.reporting.jooq.tables.records.FlowFactRecord;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;

/** Completed Fundings become pay-in facts. */
class FundingFactListenerTest extends FactListenerTest {

    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);

    /** The stored flow code, pinned by {@code FlowFactRepositoryTest}. */
    private static final short FUNDING = 1;

    @Test
    void aCompletedFundingIsRecordedAsAPayIn() {
        UUID wallet = UUID.randomUUID();
        OffsetDateTime time = OffsetDateTime.of(2026, 11, 25, 14, 7, 12, 0, IST);
        UUID event =
                TestKafka.send(Events.fundingCompleted(wallet, UUID.randomUUID(), time, "1500.50"));

        FlowFactRecord fact = awaitFact(event);

        assertThat(fact.getFlow()).isEqualTo(FUNDING);
        assertThat(fact.getSlot()).isEqualTo(OffsetDateTime.of(2026, 11, 25, 14, 0, 0, 0, IST));
        assertThat(fact.getAmount()).isEqualByComparingTo(new BigDecimal("1500.50"));
        assertThat(fact.getCurrency()).isEqualTo("INR");
    }

    @Test
    void aRedeliveredEventAddsNoRow() {
        UUID wallet = UUID.randomUUID();
        ProducerRecord<String, String> funding =
                Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "100.00");
        UUID event = TestKafka.send(funding);
        TestKafka.send(funding);
        afterAllOn(wallet);

        assertThat(dsl.fetchCount(FLOW_FACT, FLOW_FACT.EVENT_ID.eq(event))).isEqualTo(1);
    }

    @Test
    void otherWalletEventsAreSkipped() {
        UUID wallet = UUID.randomUUID();
        UUID declined =
                TestKafka.send(Events.fundingDeclined(wallet, UUID.randomUUID(), Events.now()));
        UUID provisioned =
                TestKafka.send(Events.walletProvisioned(wallet, UUID.randomUUID(), Events.now()));
        afterAllOn(wallet);

        assertThat(dsl.fetchCount(FLOW_FACT, FLOW_FACT.EVENT_ID.in(declined, provisioned)))
                .isZero();
        assertThat(TestKafka.deadLettered(WALLET_TOPIC, declined)).isFalse();
        assertThat(TestKafka.deadLettered(WALLET_TOPIC, provisioned)).isFalse();
    }

    /** Its day can only be its own, so no other time stands in: the DLT, at once. */
    @Test
    void anEventWithoutATimeGoesToTheDlt() {
        ProducerRecord<String, String> timeless =
                Events.fundingCompleted(
                        UUID.randomUUID(), UUID.randomUUID(), Events.now(), "100.00");
        timeless.headers().remove("ce_time");

        assertPoison(timeless);
    }

    @Test
    void aZeroAmountGoesToTheDlt() {
        assertPoison(
                Events.fundingCompleted(
                        UUID.randomUUID(), UUID.randomUUID(), Events.now(), "0.00"));
    }

    /** ADR-0004: INR only for now, so another currency is refused before the table's check. */
    @Test
    void aCurrencyOtherThanInrGoesToTheDlt() {
        assertPoison(
                Events.fundingCompleted(
                        UUID.randomUUID(), UUID.randomUUID(), Events.now(), "100.00", "USD"));
    }

    /** ADR-0004: an INR amount has at most two decimals. */
    @Test
    void aThirdDecimalGoesToTheDlt() {
        assertPoison(
                Events.fundingCompleted(
                        UUID.randomUUID(), UUID.randomUUID(), Events.now(), "100.005"));
    }

    private void assertPoison(ProducerRecord<String, String> funding) {
        UUID poison = TestKafka.send(funding);
        afterAllOn(UUID.fromString(funding.key()));

        assertThat(dsl.fetchCount(FLOW_FACT, FLOW_FACT.EVENT_ID.eq(poison))).isZero();
        assertThat(TestKafka.deadLettered(WALLET_TOPIC, poison)).isTrue();
    }

    /** Waits until every event sent before now on the Wallet's key is handled. */
    private void afterAllOn(UUID wallet) {
        awaitFact(
                TestKafka.send(
                        Events.fundingCompleted(wallet, UUID.randomUUID(), Events.now(), "1.00")));
    }
}
