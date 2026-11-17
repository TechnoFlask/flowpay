package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.notification.inbox.usecase.MarkNotificationRead;
import io.github.technoflask.flowpay.notification.inbox.usecase.exception.NotificationNotFoundException;
import io.github.technoflask.flowpay.platform.CurrentCustomerId;
import io.github.technoflask.flowpay.platform.Problems;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /v1/notifications/{id}/read}: 204, also when already read. Another Customer's
 * Notification is 404, the platform's own not-found, exactly as for one that does not exist.
 */
@RestController
@RequiredArgsConstructor
public class MarkNotificationReadController {

    private final MarkNotificationRead markNotificationRead;

    @PostMapping("/v1/notifications/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void markRead(@CurrentCustomerId UUID customerId, @PathVariable UUID id) {
        markNotificationRead.markRead(customerId, id);
    }

    @ExceptionHandler(NotificationNotFoundException.class)
    ProblemDetail notFound() {
        return Problems.notFound();
    }
}
