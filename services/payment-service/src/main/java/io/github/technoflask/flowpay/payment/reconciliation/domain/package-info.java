/**
 * The daily reconciliation's rules, in plain Java (S-24): what each Stripe line and each of our
 * records should have on the other side, and what a disagreement is called. The ports say what the
 * check reads; the Stripe adapter and the owning features implement them.
 */
@NullMarked
package io.github.technoflask.flowpay.payment.reconciliation.domain;

import org.jspecify.annotations.NullMarked;
