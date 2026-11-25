package io.github.technoflask.flowpay.wallet.activity.domain;

/**
 * What the caller asked Activity to include beyond the default. Each source applies what concerns
 * its own movements and ignores the rest.
 *
 * @param includeCancelled whether to list Cancelled movements: abandoned top-ups, which moved no
 *     money and are hidden by default (S-18.11)
 */
public record ActivityFilter(boolean includeCancelled) {

    /** What Activity shows unless asked otherwise. */
    public static final ActivityFilter DEFAULT = new ActivityFilter(false);

    /** The default, plus Cancelled movements. */
    public static final ActivityFilter WITH_CANCELLED = new ActivityFilter(true);
}
