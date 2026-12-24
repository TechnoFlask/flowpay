package io.github.technoflask.flowpay.reporting.shared;

import java.time.ZoneId;

/** Reporting's days are India's (ADR-0014): a fact's day, today, and a range's bounds. */
public final class Days {

    public static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    private Days() {}
}
