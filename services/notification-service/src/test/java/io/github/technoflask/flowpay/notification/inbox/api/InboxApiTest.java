package io.github.technoflask.flowpay.notification.inbox.api;

import static io.github.technoflask.flowpay.notification.jooq.Tables.NOTIFICATION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import io.github.technoflask.flowpay.notification.inbox.Events;
import io.github.technoflask.flowpay.notification.inbox.ServiceTest;
import io.github.technoflask.flowpay.notification.inbox.domain.NewNotification;
import io.github.technoflask.flowpay.notification.inbox.domain.NotificationType;
import io.github.technoflask.flowpay.notification.inbox.persistence.NotificationRepository;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * {@code GET /v1/notifications} and {@code POST /v1/notifications/{id}/read} (issue #12). A
 * Customer sees and marks only their own Notifications; anyone else's is answered 404, exactly like
 * one that does not exist (ADR-0010).
 */
class InboxApiTest extends ServiceTest {

    @Autowired private MockMvcTester mvc;
    @Autowired private NotificationRepository notifications;
    @Autowired private DSLContext dsl;

    @Test
    void aCustomerSeesOnlyTheirOwnNotificationsNewestFirst() {
        UUID customer = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        UUID first = notify(customer);
        notify(other);
        UUID second = notify(customer);

        MvcTestResult inbox = list(customer, "");

        assertThat(inbox).hasStatusOk();
        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[*].id")
                .asArray()
                .containsExactly(second.toString(), first.toString());
        assertThat(inbox).bodyJson().extractingPath("$.nextCursor").isNull();
    }

    /** Arrival order: a replayed event's Notification is on top, with its old time. */
    @Test
    void aLateNotificationOfAnOldEventIsStillOnTop() {
        UUID customer = UUID.randomUUID();
        UUID recent = notify(customer);
        UUID late = notify(customer, Events.now().minusDays(3));

        assertThat(list(customer, ""))
                .bodyJson()
                .extractingPath("$.items[*].id")
                .asArray()
                .containsExactly(late.toString(), recent.toString());
    }

    @Test
    void timestampsAreUtcWhateverTheServersTimeZone() {
        UUID customer = UUID.randomUUID();
        UUID notification = notify(customer);
        assertThat(markRead(customer, notification)).hasStatus(HttpStatus.NO_CONTENT);

        MvcTestResult inbox = list(customer, "");

        // The test JVM runs in Asia/Kolkata (java-conventions), so a leaked offset shows as +05:30.
        assertThat(inbox)
                .bodyJson()
                .extractingPath("$.items[0].occurredAt")
                .asString()
                .endsWith("Z");
        assertThat(inbox).bodyJson().extractingPath("$.items[0].readAt").asString().endsWith("Z");
    }

    @Test
    void theInboxPagesNewestFirstWithACursor() {
        UUID customer = UUID.randomUUID();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.addFirst(notify(customer).toString());
        }

        MvcTestResult page1 = list(customer, "?limit=2");
        assertThat(page1)
                .bodyJson()
                .extractingPath("$.items[*].id")
                .asArray()
                .containsExactly(ids.get(0), ids.get(1));
        assertThat(page1).bodyJson().extractingPath("$.nextCursor").isEqualTo(ids.get(1));

        MvcTestResult page2 = list(customer, "?limit=2&cursor=" + ids.get(1));
        assertThat(page2)
                .bodyJson()
                .extractingPath("$.items[*].id")
                .asArray()
                .containsExactly(ids.get(2), ids.get(3));
        assertThat(page2).bodyJson().extractingPath("$.nextCursor").isEqualTo(ids.get(3));

        MvcTestResult page3 = list(customer, "?limit=2&cursor=" + ids.get(3));
        assertThat(page3)
                .bodyJson()
                .extractingPath("$.items[*].id")
                .asArray()
                .containsExactly(ids.get(4));
        assertThat(page3).bodyJson().extractingPath("$.nextCursor").isNull();
    }

    @Test
    void anEmptyInboxIsAnEmptyPage() {
        MvcTestResult inbox = list(UUID.randomUUID(), "");

        assertThat(inbox).hasStatusOk();
        assertThat(inbox).bodyJson().extractingPath("$.items").asArray().isEmpty();
        assertThat(inbox).bodyJson().extractingPath("$.nextCursor").isNull();
    }

    @Test
    void aPageSizeOutsideOneToAHundredIsRejected() {
        UUID customer = UUID.randomUUID();

        for (String limit : List.of("0", "101")) {
            MvcTestResult result = list(customer, "?limit=" + limit);
            assertThat(result).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
            assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("VALIDATION_FAILED");
        }
    }

    @Test
    void aCustomerMarksTheirOwnNotificationReadAndAgainIsANoOp() {
        UUID customer = UUID.randomUUID();
        UUID notification = notify(customer);

        assertThat(markRead(customer, notification)).hasStatus(HttpStatus.NO_CONTENT);
        OffsetDateTime readAt = readAt(notification);
        assertThat(readAt).isNotNull();
        assertThat(list(customer, "")).bodyJson().extractingPath("$.items[0].readAt").isNotNull();

        assertThat(markRead(customer, notification)).hasStatus(HttpStatus.NO_CONTENT);
        assertThat(readAt(notification)).isEqualTo(readAt);
    }

    @Test
    void aCustomerCannotMarkAnotherCustomersNotificationAndGets404Not403() {
        UUID owner = UUID.randomUUID();
        UUID notification = notify(owner);

        MvcTestResult result = markRead(UUID.randomUUID(), notification);

        assertNotFound(result);
        assertThat(readAt(notification)).isNull();
    }

    @Test
    void anotherCustomersNotificationLooksExactlyLikeOneThatDoesNotExist() {
        UUID notification = notify(UUID.randomUUID());
        UUID stranger = UUID.randomUUID();

        MvcTestResult foreign = markRead(stranger, notification);
        MvcTestResult missing = markRead(stranger, UUID.randomUUID());

        for (MvcTestResult result : List.of(foreign, missing)) {
            assertNotFound(result);
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.type")
                    .isEqualTo("urn:flowpay:problem:NOT_FOUND");
            assertThat(result)
                    .bodyJson()
                    .extractingPath("$.detail")
                    .isEqualTo("The resource was not found.");
        }
    }

    @Test
    void theInboxNeedsABearerToken() {
        assertThat(mvc.get().uri("/v1/notifications").exchange())
                .hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.post().uri("/v1/notifications/{id}/read", UUID.randomUUID()).exchange())
                .hasStatus(HttpStatus.UNAUTHORIZED);
    }

    private static void assertNotFound(MvcTestResult result) {
        assertThat(result)
                .hasStatus(HttpStatus.NOT_FOUND)
                .hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
        assertThat(result).bodyJson().extractingPath("$.code").isEqualTo("NOT_FOUND");
    }

    private UUID notify(UUID customer) {
        return notify(customer, Events.now());
    }

    private UUID notify(UUID customer, OffsetDateTime occurredAt) {
        UUID event = UUID.randomUUID();
        NewNotification notification =
                new NewNotification(
                        customer, event, NotificationType.KYC_VERIFIED, "body", occurredAt);
        assertThat(notifications.insert(notification)).isTrue();
        return dsl.select(NOTIFICATION.ID)
                .from(NOTIFICATION)
                .where(NOTIFICATION.SOURCE_EVENT_ID.eq(event))
                .fetchSingle(NOTIFICATION.ID);
    }

    private OffsetDateTime readAt(UUID notification) {
        return dsl.select(NOTIFICATION.READ_AT)
                .from(NOTIFICATION)
                .where(NOTIFICATION.ID.eq(notification))
                .fetchSingle(NOTIFICATION.READ_AT);
    }

    private MvcTestResult list(UUID customer, String query) {
        return mvc.get()
                .uri("/v1/notifications" + query)
                .with(jwt().jwt(token -> token.subject(customer.toString())))
                .exchange();
    }

    private MvcTestResult markRead(UUID customer, UUID notification) {
        return mvc.post()
                .uri("/v1/notifications/{id}/read", notification)
                .with(jwt().jwt(token -> token.subject(customer.toString())))
                .exchange();
    }
}
