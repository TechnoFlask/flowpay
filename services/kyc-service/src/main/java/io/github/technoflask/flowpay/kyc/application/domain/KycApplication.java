package io.github.technoflask.flowpay.kyc.application.domain;

import io.github.technoflask.flowpay.platform.ids.UuidV7;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The decision record of a KYC Application: status, outcome and timestamps. The identity details
 * are not part of it: they live apart as encrypted evidence, which can be purged while this record
 * is kept.
 */
public final class KycApplication {

    private final UUID id;
    private final UUID customerId;
    private final KycStatus status;
    private final RejectionReason rejectionReason;
    private final Instant submittedAt;
    private final Instant decidedAt;

    private KycApplication(
            UUID id,
            UUID customerId,
            KycStatus status,
            RejectionReason rejectionReason,
            Instant submittedAt,
            Instant decidedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.customerId = Objects.requireNonNull(customerId, "customerId");
        this.status = Objects.requireNonNull(status, "status");
        this.submittedAt = Objects.requireNonNull(submittedAt, "submittedAt");
        // The table's CHECK constraints, so a bad row fails at load, not later.
        if ((status == KycStatus.REJECTED) != (rejectionReason != null)) {
            throw new IllegalStateException("A rejection reason goes with REJECTED only");
        }
        if ((status == KycStatus.SUBMITTED) != (decidedAt == null)) {
            throw new IllegalStateException("Only a decided application has decidedAt");
        }
        this.rejectionReason = rejectionReason;
        this.decidedAt = decidedAt;
    }

    /** The id is made here, before the save: the evidence and the event need it (ADR-0005). */
    public static KycApplication submit(UUID customerId, Instant now) {
        return new KycApplication(
                UuidV7.generate(), customerId, KycStatus.SUBMITTED, null, now, null);
    }

    /** For persistence, from a stored row. */
    public static KycApplication restore(
            UUID id,
            UUID customerId,
            KycStatus status,
            RejectionReason rejectionReason,
            Instant submittedAt,
            Instant decidedAt) {
        return new KycApplication(id, customerId, status, rejectionReason, submittedAt, decidedAt);
    }

    public UUID id() {
        return id;
    }

    public UUID customerId() {
        return customerId;
    }

    public KycStatus status() {
        return status;
    }

    public Optional<RejectionReason> rejectionReason() {
        return Optional.ofNullable(rejectionReason);
    }

    public Instant submittedAt() {
        return submittedAt;
    }

    public Optional<Instant> decidedAt() {
        return Optional.ofNullable(decidedAt);
    }

    /** Awaiting a verification outcome. A Customer has at most one open application. */
    public boolean isOpen() {
        return status == KycStatus.SUBMITTED;
    }

    @Override
    public String toString() {
        return "KycApplication[id=" + id + ", status=" + status + "]";
    }
}
