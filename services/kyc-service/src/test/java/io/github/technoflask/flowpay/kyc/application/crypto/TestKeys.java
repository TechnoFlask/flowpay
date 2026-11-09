package io.github.technoflask.flowpay.kyc.application.crypto;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

/** Fresh random keys, base64-encoded the way they arrive from configuration. */
final class TestKeys {

    private static final SecureRandom RANDOM = new SecureRandom();

    static String base64(int bytes) {
        byte[] key = new byte[bytes];
        RANDOM.nextBytes(key);
        return Base64.getEncoder().encodeToString(key);
    }

    static KycCryptoProperties.Encryption encryption(String activeKeyId, String... keyIds) {
        Map<String, String> keys = new java.util.HashMap<>();
        for (String id : keyIds) {
            keys.put(id, base64(32));
        }
        return new KycCryptoProperties.Encryption(activeKeyId, keys);
    }

    static KycCryptoProperties.Hmac hmac(String keyId) {
        return new KycCryptoProperties.Hmac(keyId, base64(32));
    }

    private TestKeys() {}
}
