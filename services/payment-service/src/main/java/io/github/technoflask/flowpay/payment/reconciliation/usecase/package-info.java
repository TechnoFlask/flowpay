/**
 * The reconciliation's steps, each one an activity of the day's workflow (S-24): start a run, check
 * Stripe's statement a page at a time, check our records a page at a time, finish. Plus the dead
 * man's switch, the metric that notices when no run finishes at all (S-24.7).
 */
@NullMarked
package io.github.technoflask.flowpay.payment.reconciliation.usecase;

import org.jspecify.annotations.NullMarked;
