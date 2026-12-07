/**
 * Temporal activity contracts (ADR-0013): the interfaces a service implements on its own task queue
 * so another service's workflows can call it. One sub-package per implementing context, such as
 * {@code contracts.activities.wallet}.
 *
 * <p>A running workflow outlives deployments, and Temporal replays it against its stored history:
 * the activity's type name and its arguments and results as JSON. So a contract is versioned like a
 * public API, by these rules:
 *
 * <ul>
 *   <li>Every activity method pins its type name with {@code @ActivityMethod(name = "...")}.
 *       Without it the name is the Java method name, and renaming the method would strand every
 *       workflow that already scheduled it. Same idea as the events' {@code TYPE} strings.
 *   <li>Records only gain fields, and only optional ones ({@code @Nullable}, old senders leave them
 *       out). A field is never removed, renamed or re-typed, and an enum never gains a constant an
 *       older reader can't parse.
 *   <li>A change of behaviour is a new activity ({@code OpenFundingV2}), not an edited one; the old
 *       one stays until no running workflow can call it.
 * </ul>
 *
 * <p>Amounts travel as plain decimal strings in the currency's scale (ADR-0004), as in events.
 *
 * <p>Each record's compact constructor refuses a missing required field, so the workflow that
 * builds a bad request fails there, in its own code, before anything is scheduled. A request that
 * still arrives without one (a contract mismatch between deployments) fails while Temporal decodes
 * it, before the activity runs; that failure is retried, and shows up as a stuck activity.
 */
@NullMarked
package io.github.technoflask.flowpay.contracts.activities;

import org.jspecify.annotations.NullMarked;
