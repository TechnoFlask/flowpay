package io.github.technoflask.flowpay.notification.live;

import java.util.UUID;

/**
 * Something changed for a Customer. Published inside the transaction that records the change, and
 * sent to their tabs once it commits.
 *
 * @param type tells the web app what to fetch again, such as {@code FUNDING_COMPLETED}. It carries
 *     no amount or balance: a tab can miss an event, so it must always ask for the real state
 */
public record LiveEvent(UUID customerId, String type) {}
