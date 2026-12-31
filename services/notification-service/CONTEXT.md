# Notification

Tells Customers, in-app, when something about their money or KYC has completed or changed: saved in their Inbox, and live to the browser tabs they have open. It reacts only to events from other contexts.

## Language

**Notification**:
An in-app message telling a Customer that something about their money or KYC has completed or changed.
_Avoid_: Alert, message

**Inbox**:
A Customer's list of Notifications, each marked read or unread, the last to arrive first. Not the `inbox` table, which is the platform's list of processed events.

**Live event**:
A hint to a Customer's open browser tabs that something changed, so they fetch it again. It says what kind of change, never an amount, and is not kept.
_Avoid_: Push notification
