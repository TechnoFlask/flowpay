package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.notification.inbox.api.dto.NotificationResponse;
import io.github.technoflask.flowpay.notification.inbox.usecase.ListNotifications;
import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /v1/notifications}: the caller's Inbox, newest first, a cursor page at a time. */
@RestController
@RequiredArgsConstructor
public class ListNotificationsController {

    private final ListNotifications listNotifications;

    @GetMapping("/v1/notifications")
    NotificationResponse.Page list(
            @CurrentCustomerId UUID customerId,
            @RequestParam(required = false) @Nullable UUID cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        ListNotifications.Page page = listNotifications.list(customerId, cursor, limit);
        return new NotificationResponse.Page(
                page.items().stream().map(NotificationResponse::of).toList(), page.nextCursor());
    }
}
