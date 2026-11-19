package io.github.technoflask.flowpay.notification.inbox.usecase.exception;

/**
 * The Customer has no such Notification: it does not exist, or it belongs to someone else. The two
 * are deliberately not told apart.
 */
public class NotificationNotFoundException extends RuntimeException {

    public NotificationNotFoundException() {
        super("No such Notification for this Customer");
    }
}
