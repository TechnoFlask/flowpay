/**
 * What FlowPay services share with each other, and nothing else: no domain types, no tables. One
 * sub-package per kind of contract:
 *
 * <ul>
 *   <li>{@code contracts.events}: payloads of public events on Kafka (ADR-0002, ADR-0011);
 *   <li>{@code contracts.activities}: Temporal activity interfaces a service implements for another
 *       service's workflows (ADR-0013).
 * </ul>
 *
 * <p>Each kind has one sub-package per providing context, such as {@code contracts.events.kyc}.
 */
@NullMarked
package io.github.technoflask.flowpay.contracts;

import org.jspecify.annotations.NullMarked;
