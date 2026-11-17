/**
 * Money as a value object (ADR-0004): an amount with its currency's fixed scale, never rounded.
 * Shared by the services that compute with amounts; it holds no business rule, so it is a value
 * type like {@link java.math.BigDecimal}, not a shared domain model.
 *
 * <p>Amounts still travel as plain strings in APIs and events, never as this type, so a service
 * that only reads them (notification-service) keeps its own lenient parsing and can't be broken
 * when a producer starts holding a new currency.
 */
@NullMarked
package io.github.technoflask.flowpay.money;

import org.jspecify.annotations.NullMarked;
