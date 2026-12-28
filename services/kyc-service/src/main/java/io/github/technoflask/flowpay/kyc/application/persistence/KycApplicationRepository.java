package io.github.technoflask.flowpay.kyc.application.persistence;

import static io.github.technoflask.flowpay.kyc.jooq.tables.KycApplication.KYC_APPLICATION;

import io.github.technoflask.flowpay.kyc.application.crypto.PanHmac;
import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.KycStatus;
import io.github.technoflask.flowpay.kyc.jooq.tables.records.KycApplicationRecord;
import io.github.technoflask.flowpay.platform.time.Timestamps;
import java.time.Instant;
import java.util.List;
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
     * @throws IllegalArgumentException if a timestamp is finer than the column's microseconds
     *     (Postgres would round it, and the stored row would differ)
     */
    public boolean insertIfNoneOpen(KycApplication application, PanHmac.Digest panHmac) {
        return dsl.insertInto(KYC_APPLICATION)
                        .set(KYC_APPLICATION.ID, application.id())
                        .set(KYC_APPLICATION.CUSTOMER_ID, application.customerId())
                        .set(KYC_APPLICATION.STATUS, application.status())
                        .set(KYC_APPLICATION.PAN_HMAC, panHmac.value())
                        .set(KYC_APPLICATION.PAN_HMAC_KEY_ID, panHmac.keyId())
                        .set(
                                KYC_APPLICATION.SUBMITTED_AT,
                                Timestamps.stored(application.submittedAt()))
                        .onConflict(KYC_APPLICATION.CUSTOMER_ID)
                        .where(KYC_APPLICATION.STATUS.eq(KycStatus.SUBMITTED))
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
     * #panAlreadyVerified}: the violation propagates and aborts the transaction, so the event is
     * retried, and the retry's check finds the winner and rejects with {@code DUPLICATE_PAN}.
     *
     * @return false if the application was no longer Submitted; nothing was changed
     * @throws IllegalArgumentException if a timestamp is finer than the column's microseconds
     */
    public boolean decide(KycApplication decided) {
        return dsl.update(KYC_APPLICATION)
                        .set(KYC_APPLICATION.STATUS, decided.status())
                        .set(
                                KYC_APPLICATION.REJECTION_REASON,
                                decided.rejectionReason().orElse(null))
                        .set(
                                KYC_APPLICATION.DECIDED_AT,
                                Timestamps.stored(decided.decidedAt().orElseThrow()))
                        .where(KYC_APPLICATION.ID.eq(decided.id()))
                        .and(KYC_APPLICATION.STATUS.eq(KycStatus.SUBMITTED))
                        .execute()
                == 1;
    }

    /**
     * Whether an application with this PAN (compared by HMAC) is Verified. Checked before
     * verifying, so a duplicate is a normal rejection rather than a violation in the common case.
     * The application being verified is Submitted, so it never matches itself.
     */
    public boolean panAlreadyVerified(PanHmac.Digest panHmac) {
        return dsl.fetchExists(
                KYC_APPLICATION,
                KYC_APPLICATION
                        .PAN_HMAC
                        .eq(panHmac.value())
                        .and(KYC_APPLICATION.STATUS.eq(KycStatus.VERIFIED)));
    }

    /** Every application of the Customer, in no particular order. */
    public List<KycApplication> history(UUID customerId) {
        return dsl.selectFrom(KYC_APPLICATION)
                .where(KYC_APPLICATION.CUSTOMER_ID.eq(customerId))
                .fetch(KycApplicationRepository::toDomain);
    }

    /**
     * Every application still Submitted that was submitted at {@code latest} or before, oldest
     * first.
     */
    public List<KycApplication> openSubmittedUntil(Instant latest) {
        return dsl.selectFrom(KYC_APPLICATION)
                .where(KYC_APPLICATION.STATUS.eq(KycStatus.SUBMITTED))
                .and(KYC_APPLICATION.SUBMITTED_AT.le(latest))
                .orderBy(KYC_APPLICATION.SUBMITTED_AT)
                .fetch(KycApplicationRepository::toDomain);
    }

    private static KycApplication toDomain(KycApplicationRecord row) {
        return KycApplication.restore(
                row.getId(),
                row.getCustomerId(),
                row.getStatus(),
                row.getRejectionReason(),
                row.getSubmittedAt(),
                row.getDecidedAt());
    }
}
