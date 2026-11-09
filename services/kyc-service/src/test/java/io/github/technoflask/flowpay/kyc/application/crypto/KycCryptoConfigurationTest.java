package io.github.technoflask.flowpay.kyc.application.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class KycCryptoConfigurationTest {

    private static final String ENCRYPTION_KEY = TestKeys.base64(32);
    private static final String HMAC_KEY = TestKeys.base64(32);

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(KycCryptoConfiguration.class);

    /** Every property set and valid; each test overrides or removes one. */
    private static List<String> valid() {
        return new ArrayList<>(
                List.of(
                        "flowpay.kyc.crypto.encryption.active-key-id=k1",
                        "flowpay.kyc.crypto.encryption.keys.k1=" + ENCRYPTION_KEY,
                        "flowpay.kyc.crypto.hmac.key-id=h1",
                        "flowpay.kyc.crypto.hmac.key=" + HMAC_KEY));
    }

    private static String[] with(String property) {
        List<String> properties = valid();
        String name = property.substring(0, property.indexOf('=') + 1);
        properties.removeIf(p -> p.startsWith(name));
        properties.add(property);
        return properties.toArray(String[]::new);
    }

    private static String[] without(String name) {
        List<String> properties = valid();
        properties.removeIf(p -> p.startsWith(name + "="));
        return properties.toArray(String[]::new);
    }

    @Test
    void createsTheCipherAndTheHmac() {
        runner.withPropertyValues(valid().toArray(String[]::new))
                .run(
                        context -> {
                            assertThat(context).hasSingleBean(EvidenceCipher.class);
                            assertThat(context).hasSingleBean(PanHmac.class);
                        });
    }

    @Test
    void acceptsALongerHmacKey() {
        runner.withPropertyValues(with("flowpay.kyc.crypto.hmac.key=" + TestKeys.base64(64)))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void failsWithoutTheActiveKeyId() {
        assertFails(
                without("flowpay.kyc.crypto.encryption.active-key-id"),
                "flowpay.kyc.crypto.encryption.active-key-id is required");
    }

    @Test
    void failsWhenTheActiveKeyIsMissing() {
        assertFails(
                with("flowpay.kyc.crypto.encryption.active-key-id=k2"),
                "flowpay.kyc.crypto.encryption.keys.k2 is required");
    }

    @Test
    void failsWhenAnEncryptionKeyIsNot32Bytes() {
        assertFails(
                with("flowpay.kyc.crypto.encryption.keys.k1=" + TestKeys.base64(16)),
                "flowpay.kyc.crypto.encryption.keys.k1 must be 32 bytes, base64-encoded");
    }

    @Test
    void failsWhenAnInactiveEncryptionKeyIsInvalid() {
        assertFails(
                with("flowpay.kyc.crypto.encryption.keys.old=" + TestKeys.base64(31)),
                "flowpay.kyc.crypto.encryption.keys.old must be 32 bytes, base64-encoded");
    }

    @Test
    void failsWhenAKeyIsNotBase64() {
        assertFails(
                with("flowpay.kyc.crypto.encryption.keys.k1=not base64!"),
                "flowpay.kyc.crypto.encryption.keys.k1 must be 32 bytes, base64-encoded");
    }

    @Test
    void failsWhenAKeyIdIsNotLowerCaseAlphanumeric() {
        assertFails(
                with("flowpay.kyc.crypto.encryption.active-key-id=Key-1"),
                "flowpay.kyc.crypto.encryption.active-key-id must match [a-z0-9]{1,32}");
    }

    @Test
    void failsWithoutTheHmacKeyId() {
        assertFails(
                without("flowpay.kyc.crypto.hmac.key-id"),
                "flowpay.kyc.crypto.hmac.key-id is required");
    }

    @Test
    void failsWithoutTheHmacKey() {
        assertFails(
                without("flowpay.kyc.crypto.hmac.key"), "flowpay.kyc.crypto.hmac.key is required");
    }

    @Test
    void failsWhenTheHmacKeyIsShorterThan32Bytes() {
        assertFails(
                with("flowpay.kyc.crypto.hmac.key=" + TestKeys.base64(31)),
                "flowpay.kyc.crypto.hmac.key must be at least 32 bytes, base64-encoded");
    }

    @Test
    void failsWithNoCryptoConfigurationAtAll() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    private void assertFails(String[] properties, String message) {
        runner.withPropertyValues(properties)
                .run(
                        context -> {
                            assertThat(context).hasFailed();
                            Throwable root = context.getStartupFailure();
                            while (root.getCause() != null) {
                                root = root.getCause();
                            }
                            assertThat(root)
                                    .isInstanceOf(IllegalStateException.class)
                                    .hasMessage(message);
                            for (Throwable t = context.getStartupFailure();
                                    t != null;
                                    t = t.getCause()) {
                                assertThat(String.valueOf(t.getMessage()))
                                        .doesNotContain(ENCRYPTION_KEY, HMAC_KEY);
                            }
                        });
    }
}
