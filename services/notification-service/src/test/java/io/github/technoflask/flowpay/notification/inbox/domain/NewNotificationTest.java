package io.github.technoflask.flowpay.notification.inbox.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.junit.jupiter.api.Test;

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
    void everyTemplateRendersToOneLineWithNoPlaceholderLeft() {
        for (NewNotification notification :
                new NewNotification[] {
                    NewNotification.kycVerified(EVENT, OCCURRED_AT, CUSTOMER),
                    NewNotification.kycRejected(EVENT, OCCURRED_AT, CUSTOMER),
                    NewNotification.walletProvisioned(
                            EVENT, OCCURRED_AT, CUSTOMER, "lucky.comet.04217@flowpay")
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
