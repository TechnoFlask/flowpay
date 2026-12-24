package io.github.technoflask.flowpay.notification.inbox.domain;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

class NewNotificationTest {

    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final UUID EVENT = UUID.randomUUID();
    private static final OffsetDateTime TIME = OffsetDateTime.parse("2026-11-09T10:15:30Z");
    private static final NotificationType TYPE = NotificationType.KYC_VERIFIED;

    @Test
    void aNotificationNeedsEveryPart() {
        assertRefused(() -> new NewNotification(null, EVENT, TYPE, "body", TIME));
        assertRefused(() -> new NewNotification(CUSTOMER, null, TYPE, "body", TIME));
        assertRefused(() -> new NewNotification(CUSTOMER, EVENT, null, "body", TIME));
        assertRefused(() -> new NewNotification(CUSTOMER, EVENT, TYPE, null, TIME));
        assertRefused(() -> new NewNotification(CUSTOMER, EVENT, TYPE, "body", null));
    }

    private static void assertRefused(ThrowingCallable make) {
        assertThatThrownBy(make).isInstanceOf(NullPointerException.class);
    }
}
