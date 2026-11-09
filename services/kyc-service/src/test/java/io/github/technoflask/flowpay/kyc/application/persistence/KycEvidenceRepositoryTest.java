package io.github.technoflask.flowpay.kyc.application.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.kyc.application.crypto.EvidenceCipher;
import io.github.technoflask.flowpay.kyc.application.crypto.PanHmac;
import io.github.technoflask.flowpay.kyc.application.crypto.SealedEvidence;
import io.github.technoflask.flowpay.kyc.application.domain.DateOfBirth;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.KycApplication;
import io.github.technoflask.flowpay.kyc.application.domain.LegalName;
import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import io.github.technoflask.flowpay.platform.constraints.ConstraintViolation;
import io.github.technoflask.flowpay.platform.testing.ServicePostgres;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
class KycEvidenceRepositoryTest {

    private static final IdentityDetails DETAILS =
            new IdentityDetails(
                    LegalName.parse("Ananya Verma"),
                    new DateOfBirth(LocalDate.of(1990, 4, 12)),
                    Pan.parse("ABCPE1234F"));

    @Autowired private KycEvidenceRepository evidence;
    @Autowired private KycApplicationRepository applications;
    @Autowired private EvidenceCipher cipher;
    @Autowired private PanHmac panHmac;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        ServicePostgres.register(registry, "kyc");
    }

    private KycApplication savedApplication() {
        KycApplication application =
                KycApplication.submit(UUID.randomUUID(), Instant.parse("2026-11-09T06:00:00Z"));
        applications.insertIfNoneOpen(application, panHmac.digest(DETAILS.pan()));
        return application;
    }

    @Test
    void storesTheSealedEvidenceAndReadsItBack() {
        KycApplication application = savedApplication();
        SealedEvidence sealed = cipher.seal(application.id(), DETAILS);

        evidence.insert(application.id(), sealed);

        SealedEvidence stored = evidence.find(application.id()).orElseThrow();
        assertThat(stored).isEqualTo(sealed);
        assertThat(cipher.open(application.id(), stored)).isEqualTo(DETAILS);
    }

    @Test
    void findIsEmptyWithoutEvidence() {
        assertThat(evidence.find(savedApplication().id())).isEmpty();
    }

    @Test
    void refusesEvidenceForAMissingApplication() {
        UUID missing = UUID.randomUUID();

        assertThatThrownBy(() -> evidence.insert(missing, cipher.seal(missing, DETAILS)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(
                        e ->
                                assertThat(ConstraintViolation.of(e).orElseThrow().constraint())
                                        .isEqualTo("fk_kyc_evidence_application"));
    }

    @Test
    void refusesASecondEvidenceRow() {
        KycApplication application = savedApplication();
        evidence.insert(application.id(), cipher.seal(application.id(), DETAILS));

        assertThatThrownBy(
                        () ->
                                evidence.insert(
                                        application.id(), cipher.seal(application.id(), DETAILS)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(
                        e ->
                                assertThat(ConstraintViolation.of(e).orElseThrow().constraint())
                                        .isEqualTo("pk_kyc_evidence"));
    }
}
