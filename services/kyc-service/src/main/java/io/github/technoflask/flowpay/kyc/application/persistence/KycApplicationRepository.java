package io.github.technoflask.flowpay.kyc.application.persistence;

import static io.github.technoflask.flowpay.kyc.jooq.tables.KycApplication.KYC_APPLICATION;

import io.github.technoflask.flowpay.kyc.application.crypto.PanHmac;
import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.KycHistory;
import io.github.technoflask.flowpay.kyc.application.domain.KycStatus;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.kyc.jooq.tables.records.KycApplicationRecord;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/** Reads and writes {@code kyc_application}, the decision record. Saves are explicit (ADR-0008). */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class KycApplicationRepository {

    private final DSLContext dsl;

    /**
     * Inserts a new, open application unless the Customer already has one.
     *
     * <p>{@code uq_kyc_application_open_customer} decides, so two racing submissions cannot both
     * get in: the second waits for the first to commit or roll back. It is the insert's {@code ON
     * CONFLICT} arbiter, so losing is a normal outcome, not a violation, and the transaction stays
     * usable. Any other violation still throws.
     *
     * @return false if the Customer already has an open application; nothing was inserted
     * @throws IllegalArgumentException if the application is not open, or a timestamp is finer than
     *     the column's microseconds (Postgres would round it, and the stored row would differ)
     */
    public boolean insertIfNoneOpen(KycApplication application, PanHmac.Digest panHmac) {
        if (!application.isOpen()) {
            throw new IllegalArgumentException("Only an open application is inserted");
        }
        return dsl.insertInto(KYC_APPLICATION)
                        .set(KYC_APPLICATION.ID, application.id())
                        .set(KYC_APPLICATION.CUSTOMER_ID, application.customerId())
                        .set(KYC_APPLICATION.STATUS, application.status().name())
                        .set(KYC_APPLICATION.PAN_HMAC, panHmac.value())
                        .set(KYC_APPLICATION.PAN_HMAC_KEY_ID, panHmac.keyId())
                        .set(KYC_APPLICATION.SUBMITTED_AT, column(application.submittedAt()))
                        .onConflict(KYC_APPLICATION.CUSTOMER_ID)
                        .where(KYC_APPLICATION.STATUS.eq(KycStatus.SUBMITTED.name()))
                        .doNothing()
                        .execute()
                == 1;
    }

    /** The application with this id, whatever its status. */
    public Optional<KycApplication> find(UUID applicationId) {
        return dsl.selectFrom(KYC_APPLICATION)
                .where(KYC_APPLICATION.ID.eq(applicationId))
                .fetchOptional(KycApplicationRepository::toDomain);
    }

    /**
     * Records a decision. The UPDATE is guarded by {@code WHERE status = 'SUBMITTED'}, so a second
     * decision of the same application changes nothing (trg_kyc_application_terminal is the
     * backstop if that guard is ever lost).
     *
     * <p>Verifying a PAN that is already Verified for another application violates {@code
     * uq_kyc_application_verified_pan}. That only happens when two verifications race past {@link
     * #panVerifiedElsewhere}: the violation propagates and aborts the transaction, so the event is
     * retried, and the retry's check finds the winner and rejects with {@code DUPLICATE_PAN}.
     *
     * @return false if the application was no longer Submitted; nothing was changed
     * @throws IllegalArgumentException if the application is still open, or a timestamp is finer
     *     than the column's microseconds
     */
    public boolean decide(KycApplication decided) {
        if (decided.isOpen()) {
            throw new IllegalArgumentException("Only a decided application is saved as decided");
        }
        return dsl.update(KYC_APPLICATION)
                        .set(KYC_APPLICATION.STATUS, decided.status().name())
                        .set(
                                KYC_APPLICATION.REJECTION_REASON,
                                decided.rejectionReason().map(Enum::name).orElse(null))
                        .set(KYC_APPLICATION.DECIDED_AT, column(decided.decidedAt().orElseThrow()))
                        .where(KYC_APPLICATION.ID.eq(decided.id()))
                        .and(KYC_APPLICATION.STATUS.eq(KycStatus.SUBMITTED.name()))
                        .execute()
                == 1;
    }

    /**
     * Whether another application with the same PAN (compared by HMAC) is Verified. Checked before
     * verifying, so a duplicate is a normal rejection rather than a violation in the common case.
     */
    public boolean panVerifiedElsewhere(UUID applicationId) {
        // var: the jOOQ table class shares its name with the domain's KycApplication.
        var other = KYC_APPLICATION.as("other");
        var self = KYC_APPLICATION.as("self");
        return dsl.fetchExists(
                dsl.selectOne()
                        .from(other)
                        .join(self)
                        .on(other.PAN_HMAC.eq(self.PAN_HMAC))
                        .where(self.ID.eq(applicationId))
                        .and(other.ID.ne(applicationId))
                        .and(other.STATUS.eq(KycStatus.VERIFIED.name())));
    }

    /** Every application of the Customer, for the submission checks. */
    public KycHistory history(UUID customerId) {
        return new KycHistory(
                dsl.selectFrom(KYC_APPLICATION)
                        .where(KYC_APPLICATION.CUSTOMER_ID.eq(customerId))
                        .fetch(KycApplicationRepository::toDomain));
    }

    /** The Customer's most recently submitted application. */
    public Optional<KycApplication> latest(UUID customerId) {
        return dsl.selectFrom(KYC_APPLICATION)
                .where(KYC_APPLICATION.CUSTOMER_ID.eq(customerId))
                // UUIDv7 ids sort by creation, so they break a tie in submitted_at.
                .orderBy(KYC_APPLICATION.SUBMITTED_AT.desc(), KYC_APPLICATION.ID.desc())
                .limit(1)
                .fetchOptional(KycApplicationRepository::toDomain);
    }

    private static KycApplication toDomain(KycApplicationRecord row) {
        return KycApplication.restore(
                row.getId(),
                row.getCustomerId(),
                KycStatus.valueOf(row.getStatus()),
                row.getRejectionReason() == null
                        ? null
                        : RejectionReason.valueOf(row.getRejectionReason()),
                row.getSubmittedAt().toInstant(),
                row.getDecidedAt() == null ? null : row.getDecidedAt().toInstant());
    }

    private static OffsetDateTime column(Instant instant) {
        if (!instant.truncatedTo(ChronoUnit.MICROS).equals(instant)) {
            throw new IllegalArgumentException(
                    "Timestamps are stored to the microsecond; truncate before saving");
        }
        return instant.atOffset(ZoneOffset.UTC);
    }
}
