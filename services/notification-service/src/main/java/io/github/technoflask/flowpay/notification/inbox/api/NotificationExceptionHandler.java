package io.github.technoflask.flowpay.notification.inbox.api;

import io.github.technoflask.flowpay.notification.inbox.usecase.exception.NotificationNotFoundException;
import io.github.technoflask.flowpay.platform.Problems;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * The Inbox's errors as problems, for its controller only. Ordered before the platform's advice,
 * which answers everything else.
 */
@RestControllerAdvice(assignableTypes = NotificationController.class)
@Order(Ordered.HIGHEST_PRECEDENCE)
class NotificationExceptionHandler {

    /**
     * Another Customer's Notification and one that does not exist answer the same: the platform's
     * own not-found.
     */
    @ExceptionHandler(NotificationNotFoundException.class)
    ProblemDetail notFound() {
        return Problems.notFound();
    }
}
