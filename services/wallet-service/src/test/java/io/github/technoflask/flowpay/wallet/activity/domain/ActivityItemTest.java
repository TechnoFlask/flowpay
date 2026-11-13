package io.github.technoflask.flowpay.wallet.activity.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ActivityItemTest {

    private static final UUID ID = UUID.randomUUID();
    private static final Money TEN = Money.parse("10", Currency.INR);
    private static final Handle RAVI = new Handle("ravi.k@flowpay");
    private static final Instant AT = Instant.parse("2026-11-13T10:00:00Z");

    @Test
    void eachFactoryFixesTheKindAndDirectionOfItsMovement() {
        ActivityItem sent =
                ActivityItem.sent(ID, TEN, ActivityItem.Status.COMPLETED, null, RAVI, AT);
        ActivityItem received = ActivityItem.received(ID, TEN, RAVI, AT);
        ActivityItem funding =
                ActivityItem.funding(ID, TEN, ActivityItem.Status.DECLINED, "WALLET_NOT_OPEN", AT);

        assertThat(sent.kind()).isEqualTo(ActivityItem.Kind.TRANSFER);
        assertThat(sent.direction()).isEqualTo(ActivityItem.Direction.OUT);
        assertThat(sent.counterpartyHandle()).isEqualTo(RAVI);
        assertThat(received.direction()).isEqualTo(ActivityItem.Direction.IN);
        assertThat(received.status()).isEqualTo(ActivityItem.Status.COMPLETED);
        assertThat(received.declineReason()).isNull();
        assertThat(funding.kind()).isEqualTo(ActivityItem.Kind.FUNDING);
        assertThat(funding.counterpartyHandle()).isNull();
        assertThat(funding.position()).isEqualTo(new ActivityPosition(AT, ID));
    }

    @Test
    void aDeclineReasonGoesWithDeclinedAndOnlyIt() {
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                ActivityItem.sent(
                                        ID,
                                        TEN,
                                        ActivityItem.Status.COMPLETED,
                                        "WALLET_INSUFFICIENT_MAIN_BALANCE",
                                        RAVI,
                                        AT));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                ActivityItem.funding(
                                        ID, TEN, ActivityItem.Status.DECLINED, null, AT));
    }

    @Test
    void aTransferHasACounterpartyHandle() {
        assertThatNullPointerException()
                .isThrownBy(
                        () ->
                                ActivityItem.sent(
                                        ID, TEN, ActivityItem.Status.COMPLETED, null, null, AT));
        assertThatNullPointerException().isThrownBy(() -> ActivityItem.received(ID, TEN, null, AT));
    }

    @Test
    void theAmountIsPositive() {
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () -> ActivityItem.received(ID, Money.parse("0", Currency.INR), RAVI, AT));
    }
}
