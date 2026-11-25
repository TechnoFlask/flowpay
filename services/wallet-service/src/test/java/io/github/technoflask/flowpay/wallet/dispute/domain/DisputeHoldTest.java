package io.github.technoflask.flowpay.wallet.dispute.domain;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import io.github.technoflask.flowpay.money.Money;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The hold's size, its CHECK rules held in Java, and its one transition out of HELD. */
class DisputeHoldTest {

    private static final Instant NOW = Instant.parse("2026-11-23T10:00:00Z");
    private static final Instant LATER = NOW.plusSeconds(3600);
    private static final UUID FUNDING = UUID.randomUUID();
    private static final UUID WALLET = UUID.randomUUID();

    @Test
    void holdsTheDisputedAmountWhenTheMainBalanceCoversIt() {
        assertThat(DisputeHold.amountFor(inr("300"), inr("500"))).isEqualTo(inr("300"));
        assertThat(DisputeHold.amountFor(inr("300"), inr("300"))).isEqualTo(inr("300"));
    }

    @Test
    void holdsWhatIsLeftWhenTheCustomerHasSpentSome() {
        assertThat(DisputeHold.amountFor(inr("300"), inr("120.50"))).isEqualTo(inr("120.50"));
        assertThat(DisputeHold.amountFor(inr("300"), inr("0"))).isEqualTo(inr("0"));
    }

    @Test
    void aPlacedHoldIsHeldAndUnresolved() {
        UUID entry = UUID.randomUUID();

        DisputeHold hold = placed(inr("300"), entry);

        assertThat(hold.status()).isEqualTo(DisputeHoldStatus.HELD);
        assertThat(hold.holdsMoney()).isTrue();
        assertThat(hold.holdJournalEntryId()).isEqualTo(entry);
        assertThat(hold.heldAt()).isEqualTo(NOW);
        assertThat(hold.resolvedAt()).isNull();
        assertThat(hold.resolutionJournalEntryId()).isNull();
    }

    /** A zero hold still ran; it just moved nothing, so it has no Journal Entry. */
    @Test
    void aZeroHoldHasNoJournalEntry() {
        DisputeHold hold = placed(inr("0"), null);

        assertThat(hold.holdsMoney()).isFalse();
        assertThatIllegalArgumentException().isThrownBy(() -> placed(inr("0"), UUID.randomUUID()));
        assertThatIllegalArgumentException().isThrownBy(() -> placed(inr("300"), null));
    }

    @Test
    void neverHoldsMoreThanTheDisputeOrBelowZero() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> placed(inr("300.01"), UUID.randomUUID()));
        assertThatIllegalArgumentException().isThrownBy(() -> placed(inr("-1"), UUID.randomUUID()));
    }

    @Test
    void theDisputedAmountIsPositiveAndTheIdFits() {
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                DisputeHold.place(
                                        "du_1", FUNDING, WALLET, inr("0"), inr("0"), null, NOW));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                DisputeHold.place(
                                        "", FUNDING, WALLET, inr("1"), inr("0"), null, NOW));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                DisputeHold.place(
                                        "d".repeat(256),
                                        FUNDING,
                                        WALLET,
                                        inr("1"),
                                        inr("0"),
                                        null,
                                        NOW));
    }

    @Test
    void releasingRecordsTheMovementOut() {
        UUID out = UUID.randomUUID();

        DisputeHold released = placed(inr("300"), UUID.randomUUID()).release(out, LATER);

        assertThat(released.status()).isEqualTo(DisputeHoldStatus.RELEASED);
        assertThat(released.resolutionJournalEntryId()).isEqualTo(out);
        assertThat(released.resolvedAt()).isEqualTo(LATER);
        assertThat(released.heldAmount()).isEqualTo(inr("300"));
    }

    @Test
    void forfeitingAZeroHoldMovesNothing() {
        DisputeHold forfeited = placed(inr("0"), null).forfeit(null, LATER);

        assertThat(forfeited.status()).isEqualTo(DisputeHoldStatus.FORFEITED);
        assertThat(forfeited.resolutionJournalEntryId()).isNull();
        assertThatIllegalArgumentException()
                .isThrownBy(() -> placed(inr("0"), null).forfeit(UUID.randomUUID(), LATER));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> placed(inr("1"), UUID.randomUUID()).forfeit(null, LATER));
    }

    /** HELD resolves once; the use case answers a repeat before it gets here. */
    @Test
    void onlyAHeldHoldResolves() {
        DisputeHold released =
                placed(inr("300"), UUID.randomUUID()).release(UUID.randomUUID(), LATER);

        assertThatIllegalStateException()
                .isThrownBy(() -> released.forfeit(UUID.randomUUID(), LATER));
        assertThatIllegalStateException()
                .isThrownBy(() -> released.release(UUID.randomUUID(), LATER));
    }

    private static DisputeHold placed(Money held, UUID entry) {
        return DisputeHold.place("du_1", FUNDING, WALLET, inr("300"), held, entry, NOW);
    }
}
