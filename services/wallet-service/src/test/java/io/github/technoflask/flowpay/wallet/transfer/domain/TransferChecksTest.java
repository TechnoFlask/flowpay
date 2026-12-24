package io.github.technoflask.flowpay.wallet.transfer.domain;

import static io.github.technoflask.flowpay.wallet.TestMoney.inr;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_BALANCE_CAP_EXCEEDED;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_INFLOW_LIMIT_EXCEEDED;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_INSUFFICIENT_MAIN_BALANCE;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_OUTFLOW_LIMIT_EXCEEDED;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_RECIPIENT_NOT_OPEN;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_SENDER_NOT_OPEN;
import static io.github.technoflask.flowpay.wallet.transfer.domain.TransferDeclineReason.WALLET_TRANSFER_MAXIMUM_EXCEEDED;
import static io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus.CLOSED;
import static io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus.FROZEN;
import static io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus.OPEN;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.money.Money;
import io.github.technoflask.flowpay.wallet.TestTiers;
import io.github.technoflask.flowpay.wallet.limit.domain.LimitTier;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferChecks.RecipientFacts;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferChecks.SenderFacts;
import io.github.technoflask.flowpay.wallet.transfer.domain.TransferChecks.UnderLocks;
import io.github.technoflask.flowpay.wallet.wallet.domain.WalletStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The order of the checks is the point: every sender-side failure wins over every recipient-side
 * one, so a sender who could not have sent anyway never learns about the recipient. Every Limit
 * allows reaching it exactly and declines a paisa over, with the Limit's value recorded.
 *
 * <p>The tier is small so the numbers read easily: Transfer Maximum 50, Outflow 100, Inflow 200,
 * Balance Cap 300.
 */
class TransferChecksTest {

    private static final LimitTier TIER = TestTiers.small();

    @Test
    void aTransferThatPassesEveryCheckMayComplete() {
        assertThat(TransferChecks.firstFailure(scenario().facts())).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = WalletStatus.class,
            names = {"FROZEN", "CLOSED"})
    void aSenderNotOpenIsDeclined(WalletStatus status) {
        assertThat(reasonOf(scenario().senderStatus(status))).isEqualTo(WALLET_SENDER_NOT_OPEN);
    }

    @Test
    void lessMainBalanceThanTheAmountIsDeclined() {
        assertThat(reasonOf(scenario().amount("10").senderBalance("9.99")))
                .isEqualTo(WALLET_INSUFFICIENT_MAIN_BALANCE);
    }

    @ParameterizedTest
    @EnumSource(
            value = WalletStatus.class,
            names = {"FROZEN", "CLOSED"})
    void aRecipientNotOpenIsDeclined(WalletStatus status) {
        assertThat(reasonOf(scenario().recipientStatus(status)))
                .isEqualTo(WALLET_RECIPIENT_NOT_OPEN);
    }

    /** The free probe: a sender with ₹0 must not learn that the recipient is frozen. */
    @Test
    void anEmptySenderLearnsNothingAboutAFrozenRecipient() {
        assertThat(reasonOf(scenario().senderBalance("0").recipientStatus(FROZEN)))
                .isEqualTo(WALLET_INSUFFICIENT_MAIN_BALANCE);
    }

    @Test
    void theSendersOwnStatusComesBeforeEverything() {
        assertThat(
                        reasonOf(
                                scenario()
                                        .senderStatus(FROZEN)
                                        .senderBalance("0")
                                        .outflowUsed("100")
                                        .recipientStatus(CLOSED)))
                .isEqualTo(WALLET_SENDER_NOT_OPEN);
    }

    // --- Transfer Maximum ---

    @Test
    void exactlyTheTransferMaximumIsAllowed() {
        assertThat(TransferChecks.firstFailure(scenario().amount("50").facts())).isEmpty();
    }

    @Test
    void aboveTheTransferMaximumIsDeclinedWithItsValue() {
        assertThat(TransferChecks.firstFailure(scenario().amount("50.01").facts()))
                .contains(new TransferDecline(WALLET_TRANSFER_MAXIMUM_EXCEEDED, inr("50")));
    }

    /** A FROZEN or CLOSED sender is told so, whatever the amount. */
    @Test
    void aSenderNotOpenIsToldSoBeforeTheTransferMaximum() {
        assertThat(reasonOf(scenario().senderStatus(FROZEN).amount("50.01")))
                .isEqualTo(WALLET_SENDER_NOT_OPEN);
    }

    @Test
    void theTransferMaximumComesBeforeTheMainBalance() {
        assertThat(reasonOf(scenario().amount("50.01").senderBalance("0")))
                .isEqualTo(WALLET_TRANSFER_MAXIMUM_EXCEEDED);
    }

    // --- Outflow ---

    @Test
    void reachingTheOutflowLimitExactlyIsAllowed() {
        assertThat(TransferChecks.firstFailure(scenario().amount("40").outflowUsed("60").facts()))
                .isEmpty();
    }

    @Test
    void goingOverTheOutflowLimitIsDeclinedWithItsValue() {
        assertThat(
                        TransferChecks.firstFailure(
                                scenario().amount("40.01").outflowUsed("60").facts()))
                .contains(new TransferDecline(WALLET_OUTFLOW_LIMIT_EXCEEDED, inr("100")));
    }

    @Test
    void notEnoughMainBalanceComesBeforeTheOutflowLimit() {
        assertThat(reasonOf(scenario().senderBalance("0").outflowUsed("100")))
                .isEqualTo(WALLET_INSUFFICIENT_MAIN_BALANCE);
    }

    /** The second probe: an exhausted Outflow Limit must not reveal a frozen recipient. */
    @Test
    void anExhaustedOutflowLearnsNothingAboutAFrozenRecipient() {
        assertThat(reasonOf(scenario().outflowUsed("100").recipientStatus(FROZEN)))
                .isEqualTo(WALLET_OUTFLOW_LIMIT_EXCEEDED);
    }

    // --- Inflow ---

    @Test
    void reachingTheInflowLimitExactlyIsAllowed() {
        assertThat(TransferChecks.firstFailure(scenario().amount("40").inflowUsed("160").facts()))
                .isEmpty();
    }

    @Test
    void goingOverTheInflowLimitIsDeclinedWithItsValue() {
        assertThat(
                        TransferChecks.firstFailure(
                                scenario().amount("40.01").inflowUsed("160").facts()))
                .contains(new TransferDecline(WALLET_INFLOW_LIMIT_EXCEEDED, inr("200")));
    }

    @Test
    void aRecipientNotOpenComesBeforeTheirInflowLimit() {
        assertThat(reasonOf(scenario().recipientStatus(FROZEN).inflowUsed("200")))
                .isEqualTo(WALLET_RECIPIENT_NOT_OPEN);
    }

    // --- Balance Cap ---

    @Test
    void reachingTheBalanceCapExactlyIsAllowed() {
        assertThat(TransferChecks.firstFailure(scenario().amount("40").held("260").facts()))
                .isEmpty();
    }

    @Test
    void goingOverTheBalanceCapIsDeclinedWithItsValue() {
        assertThat(TransferChecks.firstFailure(scenario().amount("40.01").held("260").facts()))
                .contains(new TransferDecline(WALLET_BALANCE_CAP_EXCEEDED, inr("300")));
    }

    /** S-18.3: Pending Fundings reserve headroom, so they count like money already held. */
    @Test
    void reservedHeadroomCountsTowardsTheBalanceCap() {
        assertThat(
                        TransferChecks.firstFailure(
                                scenario().amount("40").held("200").reserved("60").facts()))
                .isEmpty();
        assertThat(
                        TransferChecks.firstFailure(
                                scenario().amount("40.01").held("200").reserved("60").facts()))
                .contains(new TransferDecline(WALLET_BALANCE_CAP_EXCEEDED, inr("300")));
    }

    @Test
    void theInflowLimitComesBeforeTheBalanceCap() {
        assertThat(reasonOf(scenario().inflowUsed("200").held("300")))
                .isEqualTo(WALLET_INFLOW_LIMIT_EXCEEDED);
    }

    private static TransferDeclineReason reasonOf(Scenario scenario) {
        return TransferChecks.firstFailure(scenario.facts())
                .map(TransferDecline::reason)
                .orElseThrow();
    }

    /** A Transfer of 10 that passes everything, until a setter changes one fact. */
    private static Scenario scenario() {
        return new Scenario();
    }

    private static final class Scenario {
        private Money amount = inr("10");
        private WalletStatus senderStatus = OPEN;
        private Money senderBalance = inr("1000");
        private Money outflowUsed = inr("0");
        private WalletStatus recipientStatus = OPEN;
        private Money inflowUsed = inr("0");
        private Money held = inr("0");
        private Money reserved = inr("0");

        Scenario amount(String value) {
            amount = inr(value);
            return this;
        }

        Scenario senderStatus(WalletStatus value) {
            senderStatus = value;
            return this;
        }

        Scenario senderBalance(String value) {
            senderBalance = inr(value);
            return this;
        }

        Scenario outflowUsed(String value) {
            outflowUsed = inr(value);
            return this;
        }

        Scenario recipientStatus(WalletStatus value) {
            recipientStatus = value;
            return this;
        }

        Scenario inflowUsed(String value) {
            inflowUsed = inr(value);
            return this;
        }

        Scenario held(String value) {
            held = inr(value);
            return this;
        }

        Scenario reserved(String value) {
            reserved = inr(value);
            return this;
        }

        UnderLocks facts() {
            return new UnderLocks(
                    amount,
                    new SenderFacts(senderStatus, senderBalance, outflowUsed, TIER),
                    new RecipientFacts(recipientStatus, inflowUsed, held, reserved, TIER));
        }
    }
}
