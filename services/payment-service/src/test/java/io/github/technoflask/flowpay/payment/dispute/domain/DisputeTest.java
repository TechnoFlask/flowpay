package io.github.technoflask.flowpay.payment.dispute.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The Dispute's CHECK rules held in Java, and the two rules that let a fresh run read how far the
 * money has got: the shortfall appears once the hold has run, and a new dispute is never LOST.
 */
class DisputeTest {

    private static final Instant OPENED = Instant.parse("2026-11-20T09:00:00Z");
    private static final Instant NOW = Instant.parse("2026-11-23T10:00:00Z");
    private static final Instant LATER = NOW.plusSeconds(3600);

    @Test
    void aNewDisputeHasNoHoldAndIsNotClosed() {
        Dispute dispute = open(DisputeStatus.OPEN);

        assertThat(dispute.status()).isEqualTo(DisputeStatus.OPEN);
        assertThat(dispute.shortfall()).isNull();
        assertThat(dispute.hasHold()).isFalse();
        assertThat(dispute.closedAt()).isNull();
        assertThat(dispute.openedAt()).isEqualTo(OPENED);
        assertThat(dispute.updatedAt()).isEqualTo(NOW);
    }

    /** Closed-first with no money to move: WON (nothing was held) and DROPPED start closed. */
    @Test
    void aDisputeFirstSeenWonOrDroppedStartsClosed() {
        assertThat(open(DisputeStatus.WON).closedAt()).isEqualTo(NOW);
        assertThat(open(DisputeStatus.DROPPED).closedAt()).isEqualTo(NOW);
    }

    /** S-22.4 amended: LOST is written after the forfeit, so a new record can't be LOST. */
    @Test
    void aNewDisputeIsNeverLost() {
        assertThatIllegalArgumentException().isThrownBy(() -> open(DisputeStatus.LOST));
    }

    @Test
    void theHoldLeavesWhatItCouldNotCoverAsTheShortfall() {
        Dispute held = open(DisputeStatus.OPEN).held(inr("120"), LATER);

        assertThat(held.shortfall()).isEqualTo(inr("180"));
        assertThat(held.hasHold()).isTrue();
        assertThat(held.updatedAt()).isEqualTo(LATER);
    }

    /** A full hold is still a hold: zero shortfall, not none. */
    @Test
    void aFullHoldHasAZeroShortfall() {
        Dispute held = open(DisputeStatus.OPEN).held(inr("300"), LATER);

        assertThat(held.shortfall()).isEqualTo(inr("0"));
        assertThat(held.hasHold()).isTrue();
    }

    @Test
    void theHoldIsRecordedOnceAndNeverExceedsTheDispute() {
        Dispute held = open(DisputeStatus.OPEN).held(inr("300"), LATER);

        assertThatIllegalStateException().isThrownBy(() -> held.held(inr("300"), LATER));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> open(DisputeStatus.OPEN).held(inr("300.01"), LATER));
    }

    /** An inquiry has no chargeback, so nothing is ever held for it. */
    @Test
    void anInquiryIsNeverHeld() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> open(DisputeStatus.INQUIRY).held(inr("0"), LATER));
    }

    @Test
    void closingSetsTheClosingTimeAndALateWinKeepsIt() {
        Dispute lost = open(DisputeStatus.OPEN).moveTo(DisputeStatus.LOST, LATER);
        Instant lateWin = LATER.plusSeconds(86_400);

        Dispute won = lost.moveTo(DisputeStatus.WON, lateWin);

        assertThat(lost.closedAt()).isEqualTo(LATER);
        assertThat(won.status()).isEqualTo(DisputeStatus.WON);
        assertThat(won.closedAt()).isEqualTo(LATER);
        assertThat(won.updatedAt()).isEqualTo(lateWin);
    }

    @Test
    void anInquiryThatEscalatesIsOpenAndNotClosed() {
        Dispute escalated = open(DisputeStatus.INQUIRY).moveTo(DisputeStatus.OPEN, LATER);

        assertThat(escalated.status()).isEqualTo(DisputeStatus.OPEN);
        assertThat(escalated.closedAt()).isNull();
    }

    @Test
    void aMoveOffTheMapIsRefused() {
        Dispute won = open(DisputeStatus.OPEN).moveTo(DisputeStatus.WON, LATER);

        assertThatIllegalStateException().isThrownBy(() -> won.moveTo(DisputeStatus.LOST, LATER));
        assertThatIllegalStateException()
                .isThrownBy(() -> open(DisputeStatus.INQUIRY).moveTo(DisputeStatus.LOST, LATER));
    }

    @Test
    void theIdAndReasonFitAndTheAmountIsPositive() {
        assertThatIllegalArgumentException().isThrownBy(() -> open("", "fraudulent", inr("1")));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> open("d".repeat(256), "fraudulent", inr("1")));
        assertThatIllegalArgumentException().isThrownBy(() -> open("du_1", "", inr("1")));
        assertThatIllegalArgumentException().isThrownBy(() -> open("du_1", "fraudulent", inr("0")));
        assertThat(open("d".repeat(255), "r".repeat(255), inr("0.01")).id()).hasSize(255);
    }

    private static Dispute open(DisputeStatus status) {
        return Dispute.open(
                "du_1",
                "pi_1",
                UUID.randomUUID(),
                inr("300"),
                "fraudulent",
                NOW.plusSeconds(7 * 86_400),
                status,
                OPENED,
                NOW);
    }

    private static Dispute open(String id, String reason, Money amount) {
        return Dispute.open(
                id,
                "pi_1",
                UUID.randomUUID(),
                amount,
                reason,
                null,
                DisputeStatus.OPEN,
                OPENED,
                NOW);
    }

    private static Money inr(String amount) {
        return new Money(new BigDecimal(amount), Currency.INR);
    }
}
