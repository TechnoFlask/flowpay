/**
 * Tells a Customer's open browser tabs, right now, that something changed. The Inbox keeps what
 * happened; this only says "look again", and forgets.
 *
 * <p>Whoever has news publishes a {@link io.github.technoflask.flowpay.notification.live.LiveEvent}
 * through Spring and doesn't know who listens. {@link
 * io.github.technoflask.flowpay.notification.live.EventStreams} does.
 */
@NullMarked
package io.github.technoflask.flowpay.notification.live;

import org.jspecify.annotations.NullMarked;
