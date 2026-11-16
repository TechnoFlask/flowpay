package io.github.technoflask.flowpay.kyc.application.persistence;

import static io.github.technoflask.flowpay.kyc.jooq.tables.KycEvidence.KYC_EVIDENCE;

import io.github.technoflask.flowpay.kyc.application.crypto.SealedEvidence;
import java.util.Optional;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.jooq.DSLContext;
import org.springframework.stereotype.Repository;

/**
 * Reads and writes {@code kyc_evidence}: one sealed row per application, insert-only for the app
 * (it has no UPDATE or DELETE grant).
 */
@Repository
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class KycEvidenceRepository {

    private final DSLContext dsl;

    public void insert(UUID applicationId, SealedEvidence evidence) {
        dsl.insertInto(KYC_EVIDENCE)
                .set(KYC_EVIDENCE.APPLICATION_ID, applicationId)
                .set(KYC_EVIDENCE.EVIDENCE_CIPHERTEXT, evidence.ciphertext())
                .set(KYC_EVIDENCE.EVIDENCE_KEY_ID, evidence.keyId())
                .execute();
    }

    /** Empty if there is none, or once it is purged. */
    public Optional<SealedEvidence> find(UUID applicationId) {
        return dsl.select(KYC_EVIDENCE.EVIDENCE_CIPHERTEXT, KYC_EVIDENCE.EVIDENCE_KEY_ID)
                .from(KYC_EVIDENCE)
                .where(KYC_EVIDENCE.APPLICATION_ID.eq(applicationId))
                .fetchOptional(row -> new SealedEvidence(row.value1(), row.value2()));
    }
}
