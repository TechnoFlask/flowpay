/**
 * The reconciliation on Temporal (S-24): a Schedule starts the nightly workflow at 02:00 in the
 * configured zone; it runs one day's workflow for yesterday (first look) and one for the day before
 * (second look); each runs the use case's steps as activities.
 */
@NullMarked
package io.github.technoflask.flowpay.payment.reconciliation.workflow;

import org.jspecify.annotations.NullMarked;
