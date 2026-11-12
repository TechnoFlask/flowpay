package io.github.technoflask.flowpay.wallet.transfer.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.Side;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The one mapping from a precise reason to what the sender may see. */
class SenderDeclineTest {

    private static final Money LIMIT = Money.parse("100000", Currency.INR);

    @ParameterizedTest
    @EnumSource(TransferDeclineReason.class)
    void everyRecipientSideReasonIsTheOneGenericCodeWithoutItsLimit(TransferDeclineReason precise) {
        SenderDecline shown = SenderDecline.of(precise, precise.isLimit() ? LIMIT : null);

        if (precise.side() == Side.RECIPIENT) {
            assertThat(shown.reason())
                    .isEqualTo(SenderDecline.Reason.WALLET_RECIPIENT_CANNOT_RECEIVE);
            assertThat(shown.limitValue()).isNull();
        } else {
            assertThat(shown.reason().name()).isEqualTo(precise.name());
            assertThat(shown.limitValue()).isEqualTo(precise.isLimit() ? LIMIT : null);
        }
    }

    @Test
    void theSenderSeesTheirOwnLimit() {
        assertThat(
                        SenderDecline.of(TransferDeclineReason.WALLET_OUTFLOW_LIMIT_EXCEEDED, LIMIT)
                                .limitValue())
                .isEqualTo(LIMIT);
    }
}
