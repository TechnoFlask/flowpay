package io.github.technoflask.flowpay.wallet.activity.domain;

/**
 * What the caller asked Activity to include beyond the default. Each source applies what concerns
 * its own movements and ignores the rest: only Fundings are ever Cancelled, so the other sources
 * take it and list the same rows either way.
 */
public enum ActivityFilter {

    /** What Activity shows unless asked otherwise. */
    DEFAULT,

    /** The default, plus Cancelled movements: abandoned top-ups, which moved no money. */
    WITH_CANCELLED
}
