package io.github.technoflask.flowpay.kyc.application.domain;

import static io.github.technoflask.flowpay.kyc.application.domain.KycStatus.REJECTED;
import static io.github.technoflask.flowpay.kyc.application.domain.KycStatus.SUBMITTED;
import static io.github.technoflask.flowpay.kyc.application.domain.KycStatus.VERIFIED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class KycApplicationTest {

    private static final UUID CUSTOMER = UUID.fromString("0f5a6c1e-8a43-4b8e-9d4c-2f9a5e7b1c3d");
    private static final Instant NOW = Instant.parse("2026-11-09T06:00:00Z");

    @Test
    void submitStartsSubmittedWithAFreshV7Id() {
        KycApplication application = KycApplication.submit(CUSTOMER, NOW);

        assertThat(application.id().version()).isEqualTo(7);
        assertThat(application.customerId()).isEqualTo(CUSTOMER);
        assertThat(application.status()).isEqualTo(SUBMITTED);
        assertThat(application.submittedAt()).isEqualTo(NOW);
        assertThat(application.decidedAt()).isEmpty();
        assertThat(application.rejectionReason()).isEmpty();
        assertThat(application.isOpen()).isTrue();
    }

    @Test
    void eachSubmissionGetsItsOwnId() {
        assertThat(KycApplication.submit(CUSTOMER, NOW).id())
                .isNotEqualTo(KycApplication.submit(CUSTOMER, NOW).id());
    }

    @Test
    void restoresARejectedApplication() {
        UUID id = UUID.randomUUID();
        Instant decided = NOW.plusSeconds(60);

        KycApplication application =
                KycApplication.restore(
                        id, CUSTOMER, REJECTED, RejectionReason.PAN_INOPERATIVE, NOW, decided);

        assertThat(application.id()).isEqualTo(id);
        assertThat(application.rejectionReason()).contains(RejectionReason.PAN_INOPERATIVE);
        assertThat(application.decidedAt()).contains(decided);
        assertThat(application.isOpen()).isFalse();
    }

    @Test
    void verifyDecidesASubmittedApplication() {
        KycApplication submitted = KycApplication.submit(CUSTOMER, NOW);
        Instant answered = NOW.plusSeconds(3);

        KycApplication verified = submitted.verify(answered);

        assertThat(verified.id()).isEqualTo(submitted.id());
        assertThat(verified.customerId()).isEqualTo(CUSTOMER);
        assertThat(verified.status()).isEqualTo(VERIFIED);
        assertThat(verified.submittedAt()).isEqualTo(NOW);
        assertThat(verified.decidedAt()).contains(answered);
        assertThat(verified.rejectionReason()).isEmpty();
        assertThat(verified.isOpen()).isFalse();
    }

    @Test
    void rejectRecordsTheReason() {
        KycApplication submitted = KycApplication.submit(CUSTOMER, NOW);
        Instant answered = NOW.plusSeconds(3);

        KycApplication rejected = submitted.reject(RejectionReason.DUPLICATE_PAN, answered);

        assertThat(rejected.id()).isEqualTo(submitted.id());
        assertThat(rejected.status()).isEqualTo(REJECTED);
        assertThat(rejected.rejectionReason()).contains(RejectionReason.DUPLICATE_PAN);
        assertThat(rejected.decidedAt()).contains(answered);
    }

    /** Immutable: deciding returns a new application and leaves the original as it was. */
    @Test
    void decidingLeavesTheOriginalSubmitted() {
        KycApplication submitted = KycApplication.submit(CUSTOMER, NOW);

        submitted.verify(NOW.plusSeconds(3));

        assertThat(submitted.status()).isEqualTo(SUBMITTED);
        assertThat(submitted.decidedAt()).isEmpty();
    }

    /** Verified and Rejected are terminal (and trg_kyc_application_terminal backs this up). */
    @Test
    void aDecidedApplicationCannotBeDecidedAgain() {
        KycApplication verified = KycApplication.submit(CUSTOMER, NOW).verify(NOW.plusSeconds(3));
        KycApplication rejected =
                KycApplication.submit(CUSTOMER, NOW)
                        .reject(RejectionReason.IDENTITY_MISMATCH, NOW.plusSeconds(3));
        Instant later = NOW.plusSeconds(60);

        assertThatThrownBy(() -> verified.verify(later)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> verified.reject(RejectionReason.IDENTITY_MISMATCH, later))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> rejected.verify(later)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> rejected.reject(RejectionReason.IDENTITY_MISMATCH, later))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void rejectNeedsAReason() {
        KycApplication submitted = KycApplication.submit(CUSTOMER, NOW);

        assertThatThrownBy(() -> submitted.reject(null, NOW.plusSeconds(3)))
                .isInstanceOf(NullPointerException.class);
    }

    /** The same rules as the table's CHECK constraints, so a bad row fails at load. */
    @Test
    void restoreEnforcesTheStatusRules() {
        UUID id = UUID.randomUUID();
        Instant decided = NOW.plusSeconds(60);

        assertThatThrownBy(() -> KycApplication.restore(id, CUSTOMER, REJECTED, null, NOW, decided))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(
                        () ->
                                KycApplication.restore(
                                        id,
                                        CUSTOMER,
                                        VERIFIED,
                                        RejectionReason.IDENTITY_MISMATCH,
                                        NOW,
                                        decided))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> KycApplication.restore(id, CUSTOMER, VERIFIED, null, NOW, null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(
                        () -> KycApplication.restore(id, CUSTOMER, SUBMITTED, null, NOW, decided))
                .isInstanceOf(IllegalStateException.class);
    }
}
