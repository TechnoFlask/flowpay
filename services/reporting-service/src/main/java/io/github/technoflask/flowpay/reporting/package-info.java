/**
 * reporting-service: the admin dashboards' read model (ADR-0014). It consumes other contexts'
 * events into its own projections, which hold no personal data, and serves them under {@code
 * /v1/admin} to the {@code admin} role only. It never reads another service's tables and publishes
 * nothing.
 */
@NullMarked
package io.github.technoflask.flowpay.reporting;

import org.jspecify.annotations.NullMarked;
