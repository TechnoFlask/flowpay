package io.github.technoflask.flowpay.platform;

import org.slf4j.Marker;
import org.slf4j.MarkerFactory;

/**
 * Something a human must look at: an ERROR log with the {@code ALERT} marker, carrying every
 * reference they need to act (ids, expected vs received). The one alerting mechanism until there is
 * a pager: log aggregation filters on the marker.
 *
 * <pre>{@code
 * log.error(Alerts.ALERT, "Top-up {} …; act on {}", topUpId, paymentIntentId);
 * }</pre>
 */
public final class Alerts {

    public static final Marker ALERT = MarkerFactory.getMarker("ALERT");

    private Alerts() {}
}
