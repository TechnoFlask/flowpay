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
                            "WALLET_NOT_OPEN")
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
