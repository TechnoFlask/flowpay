/**
 * Payloads of FlowPay's public events: records serialized as the JSON value of an outbox event
 * (ADR-0002). One sub-package per producing context, such as {@code contracts.events.kyc}.
 *
 * <p>Only public events belong here. An internal event's payload stays in its producing service, on
 * the same topic (ADR-0011); making it public later means moving its record here.
 *
 * <p>Consumers route by each payload's {@code TYPE} string, never by class name, so these records
 * can move between packages without breaking anything on the wire.
 *
 * <p>Payloads never carry PII. Amounts travel as JSON strings (ADR-0004). A breaking change is a
 * new version of the type ({@code ce_eventversion}), not an edit of an existing record.
 */
@NullMarked
package io.github.technoflask.flowpay.contracts.events;

import org.jspecify.annotations.NullMarked;
