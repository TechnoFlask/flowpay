package io.github.technoflask.flowpay.notification.inbox.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class NotificationTemplatesTest {

    private static final Amount RS_500 = rupees("500.00");
    private static final String HANDLE = "lucky.comet.04217@flowpay";

    /** 00:00 on 3 Nov in India. */
    private static final Instant TOP_UP_AT = Instant.parse("2026-11-02T18:30:00Z");

    @Test
    void kycVerifiedTellsTheCustomerTheirWalletIsComing() {
        assertThat(NotificationTemplates.kycVerified())
                .isEqualTo("Your identity is verified. We're setting up your FlowPay Wallet now.");
    }

    @Test
    void kycRejectedPointsTheCustomerToTheirNextStep() {
        assertThat(NotificationTemplates.kycRejected())
                .isEqualTo(
                        "We couldn't verify your identity. Open KYC in the app to see what you"
                                + " can do next.");
    }

    @Test
    void walletProvisionedGivesTheCustomerTheirHandle() {
        assertThat(NotificationTemplates.walletProvisioned(HANDLE))
                .isEqualTo(
                        "Your Wallet is ready. Your Handle is lucky.comet.04217@flowpay: share"
                                + " it to get paid.");
    }

    @Test
    void fundingCompletedShowsTheAmountTheIndianWay() {
        assertThat(NotificationTemplates.fundingCompleted(rupees("150000.50")))
                .isEqualTo("₹1,50,000.50 was added to your Wallet.");
    }

    /** A reason this version doesn't know, or none, gets the message without one. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "WALLET_NOT_OPEN | We couldn't add ₹500.00 to your Wallet: your Wallet is not open.",
                "WALLET_BALANCE_CAP_EXCEEDED | We couldn't add ₹500.00 to your Wallet: it would take your"
                        + " Wallet over its Balance Cap.",
                "SOMETHING_NEW | We couldn't add ₹500.00 to your Wallet.",
                " | We couldn't add ₹500.00 to your Wallet."
            })
    void fundingDeclinedGivesTheReasonItKnows(String reason, String body) {
        assertThat(NotificationTemplates.fundingDeclined(RS_500, reason)).isEqualTo(body);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "WALLET_INSUFFICIENT_MAIN_BALANCE | : your Main Balance is less than the amount.",
                "WALLET_TRANSFER_MAXIMUM_EXCEEDED | : it is more than a single Transfer may carry.",
                "WALLET_OUTFLOW_LIMIT_EXCEEDED | : it would take you over your Outflow Limit.",
                "WALLET_SENDER_NOT_OPEN | : your Wallet is not open.",
                "WALLET_RECIPIENT_CANNOT_RECEIVE | : the recipient can't receive it.",
                "SOMETHING_NEW | .",
                " | ."
            })
    void transferDeclinedGivesTheReasonItKnows(String reason, String because) {
        assertThat(NotificationTemplates.transferDeclined(RS_500, HANDLE, reason))
                .isEqualTo("We couldn't send ₹500.00 to " + HANDLE + because);
    }

    /** A hold names its top-up by amount and date, in India's time zone, never who disputed it. */
    @Test
    void disputeHoldPlacedNamesTheTopUpAndWhatIsHeld() {
        assertThat(
                        NotificationTemplates.disputeHoldPlaced(
                                rupees("120.00"), rupees("1500.00"), TOP_UP_AT))
                .isEqualTo(
                        "Your ₹1,500.00 top-up of 3 Nov 2026 was disputed with the card's bank."
                                + " We've held ₹120.00 of your Wallet until it's resolved.");
    }

    @Test
    void everyTemplateRendersToOneLineWithNoPlaceholderLeft() {
        assertThat(
                        List.of(
                                NotificationTemplates.kycVerified(),
                                NotificationTemplates.kycRejected(),
                                NotificationTemplates.walletProvisioned(HANDLE),
                                NotificationTemplates.fundingCompleted(RS_500),
                                NotificationTemplates.fundingDeclined(RS_500, "WALLET_NOT_OPEN"),
                                NotificationTemplates.transferSent(RS_500, HANDLE, "rent"),
                                NotificationTemplates.transferReceived(RS_500, HANDLE, null),
                                NotificationTemplates.transferDeclined(RS_500, HANDLE, null),
                                NotificationTemplates.disputeHoldPlaced(RS_500, RS_500, TOP_UP_AT),
                                NotificationTemplates.disputeHoldReleased(
                                        RS_500, RS_500, TOP_UP_AT),
                                NotificationTemplates.disputeHoldForfeited(
                                        RS_500, RS_500, TOP_UP_AT)))
                .allSatisfy(
                        body ->
                                assertThat(body)
                                        .doesNotContain("\n", "%s")
                                        .isEqualTo(body.strip()));
    }

    private static Amount rupees(String value) {
        return new Amount(new BigDecimal(value), "INR");
    }
}
