/**
 * Funding's inbound adapters: the Temporal activities payment-service's top-up workflow calls
 * (S-17.5), and the read-only {@code GET /v1/fundings/{id}}. Each maps its input to a use case and
 * the answer back; no business rule lives here.
 */
@NullMarked
package io.github.technoflask.flowpay.wallet.funding.api;

import org.jspecify.annotations.NullMarked;
