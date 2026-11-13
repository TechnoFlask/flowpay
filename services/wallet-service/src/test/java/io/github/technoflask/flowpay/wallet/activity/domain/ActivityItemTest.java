package io.github.technoflask.flowpay.wallet.activity.domain;

import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.wallet.domain.Handle;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ActivityItemTest {

    private static final Handle HANDLE = new Handle("ravi.k@flowpay");

    @Test
    void aDeclineReasonGoesWithDeclinedOnly() {
        assertThatIllegalArgumentException()
                .isThrownBy(
                        () ->
                                transfer(
                                        "10",
                                        ActivityItem.Status.COMPLETED,
                                        "WALLET_INSUFFICIENT_MAIN_BALANCE",
                                        HANDLE));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> transfer("10", ActivityItem.Status.DECLINED, null, HANDLE));
    }

    @Test
    void aTransferHasACounterpartyHandle() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> transfer("10", ActivityItem.Status.COMPLETED, null, null));
    }

    @Test
    void theAmountIsPositive() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> transfer("-10", ActivityItem.Status.COMPLETED, null, HANDLE));
    }

    private static ActivityItem transfer(
            String amount, ActivityItem.Status status, String declineReason, Handle handle) {
        return new ActivityItem(
                UUID.randomUUID(),
                ActivityItem.Kind.TRANSFER,
                ActivityItem.Direction.OUT,
                Money.parse(amount, Currency.INR),
                status,
                declineReason,
                handle,
                Instant.parse("2026-11-13T10:00:00Z"));
    }
}
