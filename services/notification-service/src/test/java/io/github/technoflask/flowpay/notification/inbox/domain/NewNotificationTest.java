package io.github.technoflask.flowpay.notification.inbox.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class NewNotificationTest {

    private static final UUID EVENT = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final OffsetDateTime OCCURRED_AT =
            OffsetDateTime.of(2026, 11, 9, 10, 15, 30, 0, ZoneOffset.UTC);

    @Test
    void kycVerifiedTellsTheCustomerTheirWalletIsComing() {
        NewNotification notification = NewNotification.kycVerified(EVENT, OCCURRED_AT, CUSTOMER);

        assertThat(notification.type()).isEqualTo(NotificationType.KYC_VERIFIED);
        assertThat(notification.body())
                .isEqualTo("Your identity is verified. We're setting up your FlowPay Wallet now.");
        assertThat(notification.recipientCustomerId()).isEqualTo(CUSTOMER);
        assertThat(notification.sourceEventId()).isEqualTo(EVENT);
        assertThat(notification.occurredAt()).isEqualTo(OCCURRED_AT);
    }

    @Test
    void kycRejectedPointsTheCustomerToTheirNextStep() {
        NewNotification notification = NewNotification.kycRejected(EVENT, OCCURRED_AT, CUSTOMER);

        assertThat(notification.type()).isEqualTo(NotificationType.KYC_REJECTED);
        assertThat(notification.body())
                .isEqualTo(
                        "We couldn't verify your identity. Open KYC in the app to see what you"
                                + " can do next.");
    }

    @Test
    void walletProvisionedGivesTheCustomerTheirHandle() {
        NewNotification notification =
                NewNotification.walletProvisioned(
                        EVENT, OCCURRED_AT, CUSTOMER, "lucky.comet.04217@flowpay");

        assertThat(notification.type()).isEqualTo(NotificationType.WALLET_PROVISIONED);
        assertThat(notification.body())
                .isEqualTo(
                        "Your Wallet is ready. Your Handle is lucky.comet.04217@flowpay: share"
                                + " it to get paid.");
    }

    @Test
    void fundingCompletedShowsTheAmountTheIndianWay() {
        NewNotification notification =
                NewNotification.fundingCompleted(
                        EVENT,
                        OCCURRED_AT,
                        CUSTOMER,
                        new Amount(new BigDecimal("150000.50"), "INR"));

        assertThat(notification.type()).isEqualTo(NotificationType.FUNDING_COMPLETED);
        assertThat(notification.body()).isEqualTo("₹1,50,000.50 was added to your Wallet.");
        assertThat(notification.recipientCustomerId()).isEqualTo(CUSTOMER);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "WALLET_NOT_OPEN | We couldn't add ₹500.00 to your Wallet: your Wallet is not open.",
                "WALLET_BALANCE_CAP_EXCEEDED | We couldn't add ₹500.00 to your Wallet: it would take your"
                        + " Wallet over its Balance Cap.",
                "SOMETHING_NEW | We couldn't add ₹500.00 to your Wallet."
            })
    void fundingDeclinedGivesTheReasonItKnows(String reason, String body) {
        NewNotification notification =
                NewNotification.fundingDeclined(
                        EVENT,
                        OCCURRED_AT,
                        CUSTOMER,
                        new Amount(new BigDecimal("500.00"), "INR"),
                        reason);

        assertThat(notification.type()).isEqualTo(NotificationType.FUNDING_DECLINED);
        assertThat(notification.body()).isEqualTo(body);
    }

    @Test
    void fundingDeclinedWithoutAReasonIsGeneric() {
        assertThat(
                        NewNotification.fundingDeclined(
                                        EVENT,
                                        OCCURRED_AT,
                                        CUSTOMER,
                                        new Amount(new BigDecimal("1"), "INR"),
                                        null)
                                .body())
                .isEqualTo("We couldn't add ₹1 to your Wallet.");
    }

    private static final Amount TEN = new Amount(BigDecimal.TEN, "INR");

    /**
     * A hold names its top-up by amount and date, in India's time zone, and never who disputed it.
     */
    @Test
    void disputeHoldPlacedNamesTheTopUpAndWhatIsHeld() {
        NewNotification notification =
                NewNotification.disputeHoldPlaced(
                        EVENT,
                        OCCURRED_AT,
                        CUSTOMER,
                        new Amount(new BigDecimal("120.00"), "INR"),
                        new Amount(new BigDecimal("1500.00"), "INR"),
                        java.time.Instant.parse("2026-11-02T18:30:00Z"));

        assertThat(notification.type()).isEqualTo(NotificationType.DISPUTE_HOLD_PLACED);
        assertThat(notification.body())
                .isEqualTo(
                        "Your ₹1,500.00 top-up of 3 Nov 2026 was disputed with the card's bank."
                                + " We've held ₹120.00 of your Wallet until it's resolved.");
    }

    @Test
    void everyTemplateRendersToOneLineWithNoPlaceholderLeft() {
        for (NewNotification notification :
                new NewNotification[] {
                    NewNotification.kycVerified(EVENT, OCCURRED_AT, CUSTOMER),
                    NewNotification.kycRejected(EVENT, OCCURRED_AT, CUSTOMER),
                    NewNotification.walletProvisioned(
                            EVENT, OCCURRED_AT, CUSTOMER, "lucky.comet.04217@flowpay"),
                    NewNotification.fundingCompleted(
                            EVENT, OCCURRED_AT, CUSTOMER, new Amount(BigDecimal.TEN, "INR")),
                    NewNotification.fundingDeclined(
                            EVENT,
                            OCCURRED_AT,
                            CUSTOMER,
                            new Amount(BigDecimal.TEN, "INR"),
                            "WALLET_NOT_OPEN"),
                    NewNotification.disputeHoldPlaced(
                            EVENT, OCCURRED_AT, CUSTOMER, TEN, TEN, OCCURRED_AT.toInstant()),
                    NewNotification.disputeHoldReleased(
                            EVENT, OCCURRED_AT, CUSTOMER, TEN, TEN, OCCURRED_AT.toInstant()),
                    NewNotification.disputeHoldForfeited(
                            EVENT, OCCURRED_AT, CUSTOMER, TEN, TEN, OCCURRED_AT.toInstant())
                }) {
            assertThat(notification.body())
                    .doesNotContain("\n", "%s")
                    .isEqualTo(notification.body().strip());
        }
    }

    @Test
    void aNotificationNeedsARecipientAnEventAndATime() {
        assertThatThrownBy(() -> NewNotification.kycVerified(EVENT, OCCURRED_AT, null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> NewNotification.kycVerified(null, OCCURRED_AT, CUSTOMER))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> NewNotification.kycVerified(EVENT, null, CUSTOMER))
                .isInstanceOf(NullPointerException.class);
    }
}
