package io.github.technoflask.flowpay.platform.events;

/**
 * Applies one event's side effects. Runs inside the transaction that records the event in the
 * inbox, so it runs once per consumer group per event, unless it throws.
 *
 * <p>Any exception rolls back and is retried, then sent to the DLT; throw {@link
 * NonRetryableEventException} for an event that can never succeed. Calls outside the database (an
 * external API, say) are not covered by the inbox: they can repeat, so guard them by state.
 */
@FunctionalInterface
public interface EventHandler<T> {

    void handle(ConsumedEvent<T> event);
}
