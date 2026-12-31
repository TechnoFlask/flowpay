package io.github.technoflask.flowpay.wallet.shared;

import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * A month starts at midnight in India, whatever the server's or the reader's own clock says. One
 * place, so a month's totals and its Activity can't disagree about where it starts.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class Months {

    public static final ZoneId ZONE = ZoneId.of("Asia/Kolkata");

    public static Instant startOf(YearMonth month) {
        return month.atDay(1).atStartOfDay(ZONE).toInstant();
    }
}
