package io.github.technoflask.flowpay.wallet.transfer.domain;

import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_INSUFFICIENT_MAIN_BALANCE;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_RECIPIENT_NOT_OPEN;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_SENDER_NOT_OPEN;
import static io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus.CLOSED;
import static io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus.FROZEN;
import static io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus.OPEN;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Currency;
import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferChecks.UnderLocks;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The order of the checks is the point: every sender-side failure wins over every recipient-side
 * one, so a sender who could not have sent anyway never learns about the recipient.
 */
class TransferChecksTest {

    @Test
    void aTransferThatPassesEveryCheckMayComplete() {
        assertThat(TransferChecks.firstFailure(facts(OPEN, "100", OPEN, "100"))).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = WalletStatus.class,
            names = {"FROZEN", "CLOSED"})
    void aSenderNotOpenIsDeclined(WalletStatus status) {
        assertThat(TransferChecks.firstFailure(facts(status, "500", OPEN, "1")))
                .map(TransferChecks.Decline::reason)
                .contains(WALLET_SENDER_NOT_OPEN);
    }

    @Test
    void lessMainBalanceThanTheAmountIsDeclined() {
        assertThat(TransferChecks.firstFailure(facts(OPEN, "99.99", OPEN, "100")))
                .map(TransferChecks.Decline::reason)
                .contains(WALLET_INSUFFICIENT_MAIN_BALANCE);
    }

    @ParameterizedTest
    @EnumSource(
            value = WalletStatus.class,
            names = {"FROZEN", "CLOSED"})
    void aRecipientNotOpenIsDeclined(WalletStatus status) {
        assertThat(TransferChecks.firstFailure(facts(OPEN, "500", status, "1")))
                .map(TransferChecks.Decline::reason)
                .contains(WALLET_RECIPIENT_NOT_OPEN);
    }

    /** The free probe: a sender with ₹0 must not learn that the recipient is frozen. */
    @Test
    void anEmptySenderLearnsNothingAboutAFrozenRecipient() {
        assertThat(TransferChecks.firstFailure(facts(OPEN, "0", FROZEN, "1")))
                .map(TransferChecks.Decline::reason)
                .contains(WALLET_INSUFFICIENT_MAIN_BALANCE);
    }

    @Test
    void theSendersOwnStatusComesBeforeEverything() {
        assertThat(TransferChecks.firstFailure(facts(FROZEN, "0", CLOSED, "1")))
                .map(TransferChecks.Decline::reason)
                .contains(WALLET_SENDER_NOT_OPEN);
    }

    private static UnderLocks facts(
            WalletStatus sender, String senderBalance, WalletStatus recipient, String amount) {
        return new UnderLocks(inr(amount), sender, inr(senderBalance), recipient);
    }

    private static Money inr(String amount) {
        return Money.parse(amount, Currency.INR);
    }
}
