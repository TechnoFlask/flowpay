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

    /** A hold goes OUT and follows its dispute; the money coming back on a win goes IN. */
    @Test
    void aDisputeHoldNamesItsTopUpAndFollowsItsDispute() {
        UUID funding = UUID.randomUUID();
        ActivityItem hold =
                ActivityItem.disputeHold(ID, TEN, ActivityItem.Status.LOST, funding, AT);
        ActivityItem back = ActivityItem.disputeRelease(ID, TEN, funding, AT);

        assertThat(hold.kind()).isEqualTo(ActivityItem.Kind.DISPUTE_HOLD);
        assertThat(hold.direction()).isEqualTo(ActivityItem.Direction.OUT);
        assertThat(hold.fundingId()).isEqualTo(funding);
        assertThat(back.direction()).isEqualTo(ActivityItem.Direction.IN);
        assertThat(back.status()).isEqualTo(ActivityItem.Status.COMPLETED);
        assertThat(back.fundingId()).isEqualTo(funding);
    }

    /** HELD, RELEASED and LOST are a hold's own, and only a hold names a Funding. */
    @Test
    void holdStatusesAndTheFundingIdBelongToAHold() {
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                ActivityItem.disputeHold(
                                        ID, TEN, ActivityItem.Status.COMPLETED, ID, AT));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () -> ActivityItem.funding(ID, TEN, ActivityItem.Status.HELD, null, AT));
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                new ActivityItem(
                                        ID,
                                        ActivityItem.Kind.FUNDING,
                                        ActivityItem.Direction.IN,
                                        TEN,
                                        ActivityItem.Status.COMPLETED,
                                        null,
                                        null,
                                        AT,
                                        ID));
        assertThatNullPointerException()
                .isThrownBy(() -> ActivityItem.disputeRelease(ID, TEN, null, AT));
    }

    @Test
    void theAmountIsPositive() {
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () -> ActivityItem.received(ID, Money.parse("0", Currency.INR), RAVI, AT));
    }
}
