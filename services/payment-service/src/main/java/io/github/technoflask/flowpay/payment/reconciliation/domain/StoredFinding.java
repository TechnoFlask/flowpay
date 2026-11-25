package io.github.technoflask.flowpay.payment.reconciliation.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A finding as stored: its day, what it says, where it stands, and the run that last saw it.
 *
 * @param clearedAt when a complete run of its day stopped finding it; null unless CLEARED
 */
public record StoredFinding(
        LocalDate day,
        Finding finding,
        FindingStatus status,
        UUID lastRunId,
        @Nullable Instant clearedAt) {

    public StoredFinding {
        Objects.requireNonNull(day, "day");
        Objects.requireNonNull(finding, "finding");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(lastRunId, "lastRunId");
    }
}
