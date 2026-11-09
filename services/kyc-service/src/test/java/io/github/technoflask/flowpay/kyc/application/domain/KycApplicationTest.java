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
