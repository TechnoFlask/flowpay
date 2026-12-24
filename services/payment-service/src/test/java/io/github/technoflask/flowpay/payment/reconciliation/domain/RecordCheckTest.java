package io.github.technoflask.flowpay.payment.reconciliation.domain;

import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.AT;
import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.dispute;
import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.paise;
import static io.github.technoflask.flowpay.payment.reconciliation.domain.ReconciliationFixtures.topUp;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.payment.dispute.domain.DisputeStatus;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.Payment;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.Refund;
import io.github.technoflask.flowpay.payment.reconciliation.domain.ProviderStatement.RefundStatus;
import io.github.technoflask.flowpay.payment.topup.domain.TopUp;
import io.github.technoflask.flowpay.payment.topup.domain.TopUpState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Us → Stripe (S-24.4): each of our records against what Stripe says about it. */
class RecordCheckTest {

    private static final Payment PAID_500 = new Payment(true, paise(50_000));

    /** Only a state that says the card was charged is asked about (S-24.2). */
    @ParameterizedTest
    @EnumSource(
            value = TopUpState.class,
            names = {"AWAITING_PAYMENT", "CANCELLED"})
    void aTopUpThatSaysNoCardWasChargedIsNotAskedAbout(TopUpState state) {
        assertThat(RecordCheck.paymentToAsk(topUp(state, "pi_1"))).isNull();
    }

    @Test
    void aFundedTopUpIsAskedAboutByItsPaymentIntent() {
        assertThat(RecordCheck.paymentToAsk(topUp(TopUpState.FUNDED, "pi_1"))).isEqualTo("pi_1");
    }

    /** The case Stripe's statement alone can't show: money credited that never came in. */
    @Test
    void aFundedTopUpWithNoPaymentAtStripeIsMissing() {
        TopUp funded = topUp(TopUpState.FUNDED, "pi_1");

        assertThat(RecordCheck.payment(funded, null))
                .get()
                .extracting(Finding::kind, Finding::reference)
                .containsExactly(FindingKind.CHARGE_MISSING, "pi_1");
        assertThat(RecordCheck.payment(funded, new Payment(false, paise(0))))
                .get()
                .extracting(Finding::kind)
                .isEqualTo(FindingKind.CHARGE_MISSING);
    }

    /** Charged and not funded: normal for seconds, stuck if the day's second look still sees it. */
    @Test
    void aTopUpStillPaidIsInFlightThenAMismatch() {
        TopUp paid = topUp(TopUpState.PAID, "pi_1");

        assertThat(RecordCheck.funding(paid, Look.FIRST))
                .get()
                .extracting(Finding::kind, Finding::reference, Finding::inFlight)
                .containsExactly(FindingKind.CHARGE_NOT_FUNDED, "pi_1", true);
        assertThat(RecordCheck.funding(paid, Look.SECOND))
                .get()
                .extracting(Finding::inFlight)
                .isEqualTo(false);
    }

    @ParameterizedTest
    @EnumSource(value = TopUpState.class, mode = EnumSource.Mode.EXCLUDE, names = "PAID")
    void anyOtherStateIsNotStuckBetweenChargeAndFunding(TopUpState state) {
        assertThat(RecordCheck.funding(topUp(state, "pi_1"), Look.SECOND)).isEmpty();
    }

    @Test
    void aFundedTopUpPaidInFullAgrees() {
        assertThat(RecordCheck.payment(topUp(TopUpState.FUNDED, "pi_1"), PAID_500)).isEmpty();
    }

    /** Compared in the charge's own currency, never the settlement currency (S-24.5). */
    @Test
    void aPaymentInAnotherCurrencyDiffers() {
        Payment inDollars = new Payment(true, new ProviderAmount(50_000, "usd"));

        assertThat(RecordCheck.payment(topUp(TopUpState.FUNDED, "pi_1"), inDollars))
                .get()
                .extracting(Finding::kind)
                .isEqualTo(FindingKind.AMOUNT_DIFFERS);
    }

    @Test
    void aRefundedTopUpWhoseRefundIsntAtStripeIsMissing() {
        TopUp refunded = topUp(TopUpState.REFUNDED, "pi_1", "re_1", AT);

        assertThat(RecordCheck.refund(refunded, null, Look.FIRST))
                .get()
                .extracting(Finding::kind, Finding::reference)
                .containsExactly(FindingKind.REFUND_MISSING, "re_1");
    }

    @Test
    void aRefundedTopUpWhoseRefundFailedAtStripeIsInFlightOnTheFirstLook() {
        TopUp refunded = topUp(TopUpState.REFUNDED, "pi_1", "re_1", AT);
        Refund failed = new Refund(RefundStatus.FAILED, paise(50_000));

        assertThat(RecordCheck.refund(refunded, failed, Look.FIRST))
                .get()
                .extracting(Finding::kind, Finding::inFlight)
                .containsExactly(FindingKind.REFUND_FAILURE_UNRECORDED, true);
    }

    /** A human paid the Customer by hand, and Stripe's refund went through too: paid twice. */
    @Test
    void aSucceededRefundOnATopUpPaidBackByHandIsUnexpected() {
        TopUp manual = topUp(TopUpState.REFUNDED_MANUALLY, "pi_1", "re_1", AT);
        Refund succeeded = new Refund(RefundStatus.SUCCEEDED, paise(50_000));

        assertThat(RecordCheck.refund(manual, succeeded, Look.FIRST))
                .get()
                .extracting(Finding::kind)
                .isEqualTo(FindingKind.REFUND_UNEXPECTED);
    }

    @Test
    void aDisputeStripeDoesntHaveIsMissing() {
        assertThat(
                        RecordCheck.dispute(
                                dispute("dp_1", DisputeStatus.OPEN, "500.00"), null, Look.FIRST))
                .get()
                .extracting(Finding::kind)
                .isEqualTo(FindingKind.DISPUTE_MISSING);
    }

    /** Stripe is ahead while ours is open: the Dispute workflow catches up (S-22.7). */
    @Test
    void aDisputeStripeClosedWhileOursIsOpenIsInFlightOnTheFirstLook() {
        ProviderStatement.Dispute lost =
                new ProviderStatement.Dispute(DisputeStatus.LOST, "lost", paise(50_000));

        assertThat(
                        RecordCheck.dispute(
                                dispute("dp_1", DisputeStatus.OPEN, "500.00"), lost, Look.FIRST))
                .get()
                .extracting(Finding::kind, Finding::inFlight)
                .containsExactly(FindingKind.DISPUTE_STATUS_DIFFERS, true);
        assertThat(
                        RecordCheck.dispute(
                                dispute("dp_1", DisputeStatus.OPEN, "500.00"), lost, Look.SECOND))
                .get()
                .extracting(Finding::inFlight)
                .isEqualTo(false);
    }

    @Test
    void aDisputeInTheSameStatusForTheSameAmountAgrees() {
        ProviderStatement.Dispute open =
                new ProviderStatement.Dispute(DisputeStatus.OPEN, "needs_response", paise(50_000));

        assertThat(
                        RecordCheck.dispute(
                                dispute("dp_1", DisputeStatus.OPEN, "500.00"), open, Look.FIRST))
                .isEmpty();
    }
}
