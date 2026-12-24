package io.github.technoflask.flowpay.kyc.application.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class KycCryptoConfigurationTest {

    private static final String EVIDENCE_KEYSET = TestKeys.evidenceKeyset();
    private static final String PAN_KEYSET = TestKeys.panKeyset();

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(KycCryptoConfiguration.class);

    @Test
    void createsTheCipherAndTheFingerprint() {
        runner.withPropertyValues(evidence(EVIDENCE_KEYSET), pan(PAN_KEYSET))
                .run(
                        context -> {
                            assertThat(context).hasSingleBean(EvidenceCipher.class);
                            assertThat(context).hasSingleBean(PanHmac.class);
                        });
    }

    @Test
    void failsWithoutTheEvidenceKeyset() {
        assertFails(
                new String[] {pan(PAN_KEYSET)}, "flowpay.kyc.crypto.evidence-keyset is required");
    }

    @Test
    void failsWithoutThePanKeyset() {
        assertFails(
                new String[] {evidence(EVIDENCE_KEYSET)},
                "flowpay.kyc.crypto.pan-keyset is required");
    }

    @Test
    void failsWhenAKeysetIsNotTinkJson() {
        assertFails(
                new String[] {evidence("{\"not\":\"a keyset\"}"), pan(PAN_KEYSET)},
                "flowpay.kyc.crypto.evidence-keyset is not a Tink JSON keyset");
    }

    /** One key for two purposes is refused: each keyset must be of its own kind. */
    @Test
    void failsWhenTheKeysetsAreSwapped() {
        assertFails(
                new String[] {evidence(PAN_KEYSET), pan(EVIDENCE_KEYSET)},
                "flowpay.kyc.crypto.evidence-keyset is not a Aead keyset");
    }

    @Test
    void failsWithNoCryptoConfigurationAtAll() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    private static String evidence(String keyset) {
        return "flowpay.kyc.crypto.evidence-keyset=" + keyset;
    }

    private static String pan(String keyset) {
        return "flowpay.kyc.crypto.pan-keyset=" + keyset;
    }

    private void assertFails(String[] properties, String message) {
        runner.withPropertyValues(properties)
                .run(
                        context -> {
                            assertThat(context).hasFailed();
                            Throwable failure = context.getStartupFailure();
                            Throwable ours = failure;
                            while (ours != null && !(ours instanceof IllegalStateException)) {
                                ours = ours.getCause();
                            }
                            assertThat(ours).hasMessage(message);
                            for (Throwable t = failure; t != null; t = t.getCause()) {
                                assertThat(String.valueOf(t.getMessage()))
                                        .doesNotContain(EVIDENCE_KEYSET, PAN_KEYSET, "\"value\"");
                            }
                        });
    }
}
