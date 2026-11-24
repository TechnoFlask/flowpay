package io.github.technoflask.flowpay.payment.reconciliation.domain;

import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.AT;
import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.dispute;
import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.line;
import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.topUp;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Stripe → us (S-24.3, S-24.4): each kind of line against the record that owns it. */
class StatementLineCheckTest {

    private static final long FIVE_HUNDRED = 50_000;

    @Test
    void aChargeOnAFundedTopUpForItsAmountAgrees() {
        TopUp funded = topUp(TopUpState.FUNDED, "pi_1");

        assertThat(charge("pi_1", FIVE_HUNDRED, funded, Look.FIRST)).isEmpty();
    }

    @Test
    void aChargeNoTopUpKnowsIsUnknown() {
        assertThat(charge("pi_nobody", FIVE_HUNDRED, null, Look.FIRST))
                .get()
                .extracting(Finding::kind, Finding::reference, Finding::inFlight)
                .containsExactly(FindingKind.CHARGE_UNKNOWN, "pi_nobody", false);
    }

    @ParameterizedTest
    @EnumSource(
            value = TopUpState.class,
            names = {"CANCELLED", "FAILED"})
    void aChargeOnATopUpThatSaysNoCardWasChargedIsUnexpected(TopUpState state) {
        TopUp topUp = topUp(state, "pi_1");

        assertThat(charge("pi_1", FIVE_HUNDRED, topUp, Look.FIRST))
                .get()
                .extracting(Finding::kind, Finding::inFlight)
                .containsExactly(FindingKind.CHARGE_UNEXPECTED, false);
    }

    /** The webhook is on its way: in flight on the first look, a mismatch on the second. */
    @Test
    void aChargeOnATopUpAwaitingPaymentIsInFlightOnlyOnTheFirstLook() {
        TopUp awaiting = topUp(TopUpState.AWAITING_PAYMENT, "pi_1");

        assertThat(charge("pi_1", FIVE_HUNDRED, awaiting, Look.FIRST))
                .get()
                .extracting(Finding::kind, Finding::inFlight)
                .containsExactly(FindingKind.CHARGE_UNEXPECTED, true);
        assertThat(charge("pi_1", FIVE_HUNDRED, awaiting, Look.SECOND))
                .get()
                .extracting(Finding::inFlight)
                .isEqualTo(false);
    }

    @Test
    void aChargeForAnotherAmountDiffers() {
        TopUp funded = topUp(TopUpState.FUNDED, "pi_1");

        assertThat(charge("pi_1", 5_000, funded, Look.FIRST))
                .get()
                .extracting(Finding::kind, Finding::reference)
                .containsExactly(FindingKind.AMOUNT_DIFFERS, "pi_1");
    }

    /** Someone refunded in Stripe's dashboard and the Customer kept the money too. */
    @Test
    void aRefundOnAFundedTopUpIsUnexpected() {
        TopUp funded = topUp(TopUpState.FUNDED, "pi_1");

        assertThat(
                        StatementLineCheck.ofTopUp(
                                line(LineCategory.REFUND, "re_1", "pi_1", FIVE_HUNDRED),
                                funded,
                                Look.FIRST))
                .get()
                .extracting(Finding::kind, Finding::reference)
                .containsExactly(FindingKind.REFUND_UNEXPECTED, "re_1");
    }

    @Test
    void theRefundATopUpRecordsAgrees() {
        TopUp refunded = topUp(TopUpState.REFUNDED, "pi_1", "re_1", AT);

        assertThat(
                        StatementLineCheck.ofTopUp(
                                line(LineCategory.REFUND, "re_1", "pi_1", FIVE_HUNDRED),
                                refunded,
                                Look.FIRST))
                .isEmpty();
    }

    @Test
    void aRefundStillBeingMadeIsInFlight() {
        TopUp refunding = topUp(TopUpState.REFUNDING, "pi_1");

        assertThat(
                        StatementLineCheck.ofTopUp(
                                line(LineCategory.REFUND, "re_1", "pi_1", FIVE_HUNDRED),
                                refunding,
                                Look.FIRST))
                .get()
                .extracting(Finding::inFlight)
                .isEqualTo(true);
    }

    @Test
    void aRefundFailureOnARefundedTopUpIsUnrecordedOnTheSecondLook() {
        TopUp refunded = topUp(TopUpState.REFUNDED, "pi_1", "re_1", AT);

        assertThat(
                        StatementLineCheck.ofTopUp(
                                line(LineCategory.REFUND_FAILURE, "re_1", "pi_1", FIVE_HUNDRED),
                                refunded,
                                Look.SECOND))
                .get()
                .extracting(Finding::kind, Finding::inFlight)
                .containsExactly(FindingKind.REFUND_FAILURE_UNRECORDED, false);
    }

    @Test
    void aRefundFailureTheTopUpRecordsAgrees() {
        TopUp failed = topUp(TopUpState.REFUND_FAILED, "pi_1", "re_1", AT);

        assertThat(
                        StatementLineCheck.ofTopUp(
                                line(LineCategory.REFUND_FAILURE, "re_1", "pi_1", FIVE_HUNDRED),
                                failed,
                                Look.FIRST))
                .isEmpty();
    }

    @Test
    void aDisputeWithdrawalOnAnOpenDisputeForItsAmountAgrees() {
        assertThat(
                        StatementLineCheck.ofDispute(
                                line(LineCategory.DISPUTE, "dp_1", "pi_disputed", FIVE_HUNDRED),
                                dispute("dp_1", DisputeStatus.OPEN, "500.00"),
                                Look.FIRST))
                .isEmpty();
    }

    @Test
    void aDisputeMovementWeHaveNoRecordOfIsUnknown() {
        assertThat(
                        StatementLineCheck.ofDispute(
                                line(LineCategory.DISPUTE, "dp_1", "pi_disputed", FIVE_HUNDRED),
                                null,
                                Look.FIRST))
                .get()
                .extracting(Finding::kind)
                .isEqualTo(FindingKind.DISPUTE_UNKNOWN);
    }

    /** Won at Stripe; our workflow hasn't caught up yet. */
    @Test
    void aReversalOnAnOpenDisputeIsInFlight() {
        assertThat(
                        StatementLineCheck.ofDispute(
                                line(
                                        LineCategory.DISPUTE_REVERSAL,
                                        "dp_1",
                                        "pi_disputed",
                                        FIVE_HUNDRED),
                                dispute("dp_1", DisputeStatus.OPEN, "500.00"),
                                Look.FIRST))
                .get()
                .extracting(Finding::kind, Finding::inFlight)
                .containsExactly(FindingKind.DISPUTE_STATUS_DIFFERS, true);
    }

    @Test
    void aReversalOnALostDisputeDiffers() {
        assertThat(
                        StatementLineCheck.ofDispute(
                                line(
                                        LineCategory.DISPUTE_REVERSAL,
                                        "dp_1",
                                        "pi_disputed",
                                        FIVE_HUNDRED),
                                dispute("dp_1", DisputeStatus.LOST, "500.00"),
                                Look.FIRST))
                .get()
                .extracting(Finding::kind, Finding::inFlight)
                .containsExactly(FindingKind.DISPUTE_STATUS_DIFFERS, false);
    }

    private static Optional<Finding> charge(String pi, long minor, TopUp topUp, Look look) {
        return StatementLineCheck.ofTopUp(
                line(LineCategory.CHARGE, "ch_1", pi, minor), topUp, look);
    }
}
