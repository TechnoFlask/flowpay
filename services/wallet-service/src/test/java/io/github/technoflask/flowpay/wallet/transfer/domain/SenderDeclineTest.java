package io.github.technoflask.flowpay.wallet.transfer.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import java.util.EnumSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The one mapping from a precise reason to what the sender may see. */
class SenderDeclineTest {

    private static final Money LIMIT = Money.parse("100000", Currency.INR);

    /** The reasons about the recipient, which a sender must never tell apart. */
    private static final Set<TransferDeclineReason> RECIPIENT_SIDE =
            EnumSet.of(
                    TransferDeclineReason.WALLET_RECIPIENT_NOT_OPEN,
                    TransferDeclineReason.WALLET_INFLOW_LIMIT_EXCEEDED,
                    TransferDeclineReason.WALLET_BALANCE_CAP_EXCEEDED);

    @ParameterizedTest
    @EnumSource(TransferDeclineReason.class)
    void everyRecipientSideReasonIsTheOneGenericCodeWithoutItsLimit(TransferDeclineReason precise) {
        SenderDecline shown = SenderDecline.of(precise, precise.isLimit() ? LIMIT : null);

        if (RECIPIENT_SIDE.contains(precise)) {
            assertThat(shown.reason())
                    .isEqualTo(SenderDecline.Reason.WALLET_RECIPIENT_CANNOT_RECEIVE);
            assertThat(shown.limitValue()).isNull();
        } else {
            assertThat(shown.reason().code()).isEqualTo(precise.name());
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

    /** The wire code is spelled out per constant, and today matches the constant's name. */
    @ParameterizedTest
    @EnumSource(SenderDecline.Reason.class)
    void eachReasonHasItsWireCode(SenderDecline.Reason reason) {
        assertThat(reason.code()).isEqualTo(reason.name());
    }
}
