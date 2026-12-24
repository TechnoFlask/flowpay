package io.github.technoflask.flowpay.payment.dispute.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.payment.dispute.domain.Dispute;
import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import io.github.technoflask.flowpay.payment.topup.persistence.TopUpRepository;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * {@code dispute} against the payment database: a round trip, and every write guarded so that a
 * repeat or a racing run writes nothing.
 */
@SpringBootTest
class DisputeRepositoryTest {

    private static final Instant OPENED = Instant.parse("2026-11-20T09:00:00Z");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "payment");
    }

    @Autowired private DisputeRepository disputes;
    @Autowired private TopUpRepository topUps;

    private TopUp topUp;
    private Instant now;

    @BeforeEach
    void setUp() {
        now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        topUp = fundedTopUp();
    }

    @Test
    void aDisputeReadsBackAsItWasWritten() {
        Dispute dispute = dispute(DisputeStatus.OPEN).held(inr("120"), now);

        assertThat(disputes.insertIfNew(dispute)).isTrue();

        assertThat(disputes.find(dispute.id())).contains(dispute);
    }

    /** Nullable columns stay null: no evidence deadline, no hold yet, not closed. */
    @Test
    void anInquiryReadsBackWithItsNullsAndNoHold() {
        Dispute inquiry =
                Dispute.open(
                        disputeId(),
                        topUp.paymentIntentId(),
                        topUp.id(),
                        inr("300"),
                        "general",
                        null,
                        DisputeStatus.INQUIRY,
                        OPENED,
                        now);

        disputes.insertIfNew(inquiry);

        assertThat(disputes.find(inquiry.id())).contains(inquiry);
    }

    @Test
    void theSameDisputeTwiceKeepsTheFirst() {
        Dispute first = dispute(DisputeStatus.OPEN);
        disputes.insertIfNew(first);

        assertThat(disputes.insertIfNew(first.moveTo(DisputeStatus.WON, now))).isFalse();

        assertThat(disputes.find(first.id())).contains(first);
    }

    @Test
    void aMoveIsGuardedByTheStatusItLeaves() {
        Dispute open = dispute(DisputeStatus.OPEN);
        disputes.insertIfNew(open);
        Dispute lost = open.moveTo(DisputeStatus.LOST, now.plusSeconds(1));

        assertThat(disputes.move(DisputeStatus.OPEN, lost)).isTrue();
        assertThat(disputes.move(DisputeStatus.OPEN, open.moveTo(DisputeStatus.WON, now)))
                .isFalse();

        assertThat(disputes.find(open.id())).contains(lost);
    }

    /** S-22.5: the late win moves the record, and the closing time stays the first one. */
    @Test
    void aLateWinKeepsTheFirstClosingTime() {
        Dispute open = dispute(DisputeStatus.OPEN);
        disputes.insertIfNew(open);
        Dispute lost = open.moveTo(DisputeStatus.LOST, now.plusSeconds(1));
        disputes.move(DisputeStatus.OPEN, lost);
        Dispute won = lost.moveTo(DisputeStatus.WON, now.plusSeconds(2));

        assertThat(disputes.move(DisputeStatus.LOST, won)).isTrue();

        Dispute stored = disputes.find(open.id()).orElseThrow();
        assertThat(stored.status()).isEqualTo(DisputeStatus.WON);
        assertThat(stored.closedAt()).isEqualTo(lost.closedAt());
    }

    /** A day's records are those opened in it and those changed in it, weeks later or not. */
    @Test
    void aDayHoldsTheDisputesOpenedOrChangedInIt() {
        Dispute open = dispute(DisputeStatus.OPEN);
        disputes.insertIfNew(open);
        Instant weeksLater = OPENED.plus(Duration.ofDays(21));
        disputes.move(DisputeStatus.OPEN, open.moveTo(DisputeStatus.WON, weeksLater));

        assertThat(idsOfTheDayFrom(OPENED)).contains(open.id());
        assertThat(idsOfTheDayFrom(weeksLater)).contains(open.id());
        assertThat(idsOfTheDayFrom(OPENED.plus(Duration.ofDays(10)))).doesNotContain(open.id());
    }

    private List<String> idsOfTheDayFrom(Instant start) {
        return disputes
                .findOpenedOrChangedBetween(start, start.plus(Duration.ofDays(1)), null, 1000)
                .stream()
                .map(Dispute::id)
                .toList();
    }

    /** The first hold recorded stays, so a racing or repeated run can't overwrite it. */
    @Test
    void theShortfallIsWrittenOnce() {
        Dispute open = dispute(DisputeStatus.OPEN);
        disputes.insertIfNew(open);
        Dispute held = open.held(inr("120"), now.plusSeconds(1));

        assertThat(disputes.recordShortfall(held)).isTrue();
        assertThat(disputes.recordShortfall(open.held(inr("300"), now.plusSeconds(2)))).isFalse();

        assertThat(disputes.find(open.id()).orElseThrow().shortfall()).isEqualTo(inr("180"));
    }

    @Test
    void aShortfallWithoutAHoldIsRefused() {
        assertThatThrownBy(() -> disputes.recordShortfall(dispute(DisputeStatus.OPEN)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** fk_dispute_top_up: the PaymentIntent must be the Top-up's own. */
    @Test
    void aDisputeCanNotNameAnotherTopUpsPaymentIntent() {
        TopUp other = fundedTopUp();
        Dispute mixed =
                Dispute.open(
                        disputeId(),
                        other.paymentIntentId(),
                        topUp.id(),
                        inr("300"),
                        "fraudulent",
                        null,
                        DisputeStatus.OPEN,
                        OPENED,
                        now);

        assertThatThrownBy(() -> disputes.insertIfNew(mixed))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("fk_dispute_top_up");
    }

    private Dispute dispute(DisputeStatus status) {
        return Dispute.open(
                disputeId(),
                topUp.paymentIntentId(),
                topUp.id(),
                inr("300"),
                "fraudulent",
                now.plus(7, ChronoUnit.DAYS),
                status,
                OPENED,
                now);
    }

    private TopUp fundedTopUp() {
        UUID id = UUID.randomUUID();
        TopUp funded =
                new TopUp(
                        id,
                        UUID.randomUUID(),
                        "key-" + id,
                        inr("500"),
                        TopUpState.FUNDED,
                        null,
                        "pi_" + id.toString().replace("-", ""),
                        null,
                        now,
                        now);
        topUps.insertIfKeyIsNew(funded);
        return funded;
    }

    private static String disputeId() {
        return "du_" + UUID.randomUUID().toString().replace("-", "");
    }

    private static Money inr(String amount) {
        return new Money(new BigDecimal(amount), Currency.INR);
    }
}
