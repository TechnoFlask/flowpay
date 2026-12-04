package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.notification.inbox.api.dto.NotificationResponse;
import io.github.technoflask.flowpay.notification.inbox.usecase.ListNotifications;
import io.github.technoflask.flowpay.notification.inbox.usecase.MarkNotificationRead;
import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's Inbox (issue #12). Endpoints only: errors are answered by {@link
 * NotificationExceptionHandler}.
 */
@RestController
@RequestMapping("/v1/notifications")
@RequiredArgsConstructor
class NotificationController {

    private final ListNotifications listNotifications;
    private final MarkNotificationRead markNotificationRead;

    /** The Inbox, newest first, a cursor page at a time. */
    @GetMapping
    NotificationResponse.Page list(
            @CurrentCustomerId UUID customerId,
            @RequestParam(required = false) @Nullable UUID cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return NotificationResponse.Page.of(listNotifications.list(customerId, cursor, limit));
    }

    /** 204, also when already read. */
    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markRead(@CurrentCustomerId UUID customerId, @PathVariable UUID id) {
        markNotificationRead.markRead(customerId, id);
    }
}
