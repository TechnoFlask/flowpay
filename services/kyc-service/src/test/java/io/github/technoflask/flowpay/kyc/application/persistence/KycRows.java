package io.github.technoflask.flowpay.kyc.application.persistence;

import static io.github.technoflask.flowpay.kyc.jooq.tables.KycApplication.KYC_APPLICATION;

import io.github.technoflask.flowpay.kyc.application.domain.KycStatus;
import io.github.technoflask.flowpay.kyc.application.domain.RejectionReason;
import io.github.technoflask.flowpay.platform.ids.UuidV7;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import org.jooq.DSLContext;

/**
 * Writes decided applications straight to the table. #9 has no code path that decides one; #10 adds
 * it.
 */
public final class KycRows {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final DSLContext dsl;

    public KycRows(DSLContext dsl) {
        this.dsl = dsl;
    }

    public UUID rejected(
            UUID customerId, Instant submittedAt, Instant decidedAt, RejectionReason reason) {
        return insert(customerId, KycStatus.REJECTED, reason, submittedAt, decidedAt);
    }

    public UUID verified(UUID customerId, Instant submittedAt, Instant decidedAt) {
        return insert(customerId, KycStatus.VERIFIED, null, submittedAt, decidedAt);
    }

    private UUID insert(
            UUID customerId,
            KycStatus status,
            RejectionReason reason,
            Instant submittedAt,
            Instant decidedAt) {
        UUID id = UuidV7.generate();
        byte[] panHmac = new byte[32];
        RANDOM.nextBytes(panHmac);
        dsl.insertInto(KYC_APPLICATION)
                .set(KYC_APPLICATION.ID, id)
                .set(KYC_APPLICATION.CUSTOMER_ID, customerId)
                .set(KYC_APPLICATION.STATUS, status.name())
                .set(KYC_APPLICATION.REJECTION_REASON, reason == null ? null : reason.name())
                .set(KYC_APPLICATION.PAN_HMAC, panHmac)
                .set(KYC_APPLICATION.PAN_HMAC_KEY_ID, "test1")
                .set(KYC_APPLICATION.SUBMITTED_AT, submittedAt.atOffset(ZoneOffset.UTC))
                .set(KYC_APPLICATION.DECIDED_AT, decidedAt.atOffset(ZoneOffset.UTC))
                .execute();
        return id;
    }
}
