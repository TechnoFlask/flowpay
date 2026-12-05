package io.github.technoflask.flowpay.kyc.application.domain;

import io.github.technoflask.flowpay.platform.ids.UuidV7;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The decision record of a KYC Application: status, outcome and timestamps. The identity details
 * are not part of it: they live apart as encrypted evidence, which can be purged while this record
 * is kept.
 */
public final class KycApplication {

    private final UUID id;
    private final UUID customerId;
    private final KycStatus status;

    /** Set for a Rejected application only. */
    private final @Nullable RejectionReason rejectionReason;

    private final Instant submittedAt;

    /** Null while Submitted. */
    private final @Nullable Instant decidedAt;

    private KycApplication(
            UUID id,
            UUID customerId,
            KycStatus status,
            @Nullable RejectionReason rejectionReason,
            Instant submittedAt,
            @Nullable Instant decidedAt) {
        this.id = Objects.requireNonNull(id, "id");
        this.customerId = Objects.requireNonNull(customerId, "customerId");
        this.status = Objects.requireNonNull(status, "status");
        this.submittedAt = Objects.requireNonNull(submittedAt, "submittedAt");
        // The table's CHECK constraints, so a bad row fails at load, not later.
        if (status == KycStatus.REJECTED && rejectionReason == null) {
            throw new IllegalStateException("A rejected application needs a reason");
        }
        if (status != KycStatus.REJECTED && rejectionReason != null) {
            throw new IllegalStateException("Only a rejected application has a reason");
        }
        if (status == KycStatus.SUBMITTED && decidedAt != null) {
            throw new IllegalStateException("A submitted application has no decidedAt");
        }
        if (status != KycStatus.SUBMITTED && decidedAt == null) {
            throw new IllegalStateException("A decided application needs decidedAt");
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
            @Nullable RejectionReason rejectionReason,
            Instant submittedAt,
            @Nullable Instant decidedAt) {
        return new KycApplication(id, customerId, status, rejectionReason, submittedAt, decidedAt);
    }

    /**
     * The Identity Registry confirmed the identity details. Returns the decided application; this
     * one is unchanged.
     *
     * @param at when the registry answered
     * @throws IllegalStateException unless the application is Submitted
     */
    public KycApplication verify(Instant at) {
        requireOpen();
        return new KycApplication(
                id, customerId, KycStatus.VERIFIED, null, submittedAt, requireTime(at));
    }

    /**
     * The application is Rejected with a reason. Returns the decided application; this one is
     * unchanged.
     *
     * @param at when the registry answered (or the duplicate PAN was found)
     * @throws IllegalStateException unless the application is Submitted
     */
    public KycApplication reject(RejectionReason reason, Instant at) {
        Objects.requireNonNull(reason, "reason");
        requireOpen();
        return new KycApplication(
                id, customerId, KycStatus.REJECTED, reason, submittedAt, requireTime(at));
    }

    /** Verified and Rejected are terminal; trg_kyc_application_terminal is the backstop. */
    private void requireOpen() {
        if (!isOpen()) {
            throw new IllegalStateException("KYC application " + id + " is already " + status);
        }
    }

    private static Instant requireTime(Instant at) {
        return Objects.requireNonNull(at, "at");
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
