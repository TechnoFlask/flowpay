package io.github.technoflask.flowpay.platform.events;

/**
 * Handles an event in two steps, for a handler that must call something slow outside the database
 * (an external API, say) without holding a transaction and its connection while it waits.
 *
 * <ol>
 *   <li>{@link #prepare} runs first, outside any transaction, on every delivery: a redelivered
 *       event is prepared again, because the inbox is only checked in the next step. It must be
 *       safe to repeat, for example a read-only query. Any state it reads may change before the
 *       next step, so that step must check it again.
 *   <li>{@link #handle} then runs inside the transaction that records the event in the inbox, with
 *       what {@code prepare} returned, once per consumer group per event, unless it throws.
 * </ol>
 *
 * <p>An exception from either step is retried and then sent to the DLT, as for {@link
 * EventHandler}.
 *
 * @param <T> the payload type
 * @param <P> what {@code prepare} hands to {@code handle}
 */
public interface PreparedEventHandler<T, P> {

    P prepare(ConsumedEvent<T> event);

    void handle(ConsumedEvent<T> event, P prepared);
}
