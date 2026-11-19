package io.github.technoflask.flowpay.kyc.application.crypto;

import java.util.Base64;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Keys for the evidence cipher and the PAN HMAC, base64-encoded. Two keys, never one key for two
 * purposes.
 *
 * <p>Binding only collects the strings. {@link EvidenceCipher#from} and {@link PanHmac#from}
 * validate them when the beans are created, so a bad key fails startup with a message that names
 * the property and never shows its value. (A failed binding would print the value.)
 *
 * <p>Key ids are lower-case alphanumeric, so a key can also be set from the environment, as {@code
 * FLOWPAY_KYC_CRYPTO_ENCRYPTION_KEYS_<ID>}.
 *
 * <p>Every value is nullable: an unset property binds as null, and is reported by the validation,
 * not by the binding.
 *
 * @param encryption AES-256-GCM keys for the evidence, by id
 * @param hmac the HMAC-SHA256 key for the PAN
 */
@ConfigurationProperties("flowpay.kyc.crypto")
public record KycCryptoProperties(@Nullable Encryption encryption, @Nullable Hmac hmac) {

    static final String PREFIX = "flowpay.kyc.crypto.";
    private static final Pattern KEY_ID = Pattern.compile("[a-z0-9]{1,32}");

    /**
     * @param activeKeyId the key new evidence is sealed with
     * @param keys every key evidence may still be sealed with. Rotate by adding a key and making it
     *     active; keep the old one while rows use it. Empty, never null, when unset.
     */
    public record Encryption(@Nullable String activeKeyId, Map<String, String> keys) {

        public Encryption {
            // Binding passes null for an unset map.
            keys = keys == null ? Map.of() : Map.copyOf(keys);
        }

        @Override
        public String toString() {
            return "Encryption[activeKeyId="
                    + activeKeyId
                    + ", keys="
                    + new TreeSet<>(keys.keySet())
                    + "]";
        }
    }

    /**
     * @param keyId recorded with each HMAC. There is one key: uniqueness compares HMACs across
     *     rows, so rotating it means recomputing every row.
     * @param key at least 32 bytes
     */
    public record Hmac(@Nullable String keyId, @Nullable String key) {

        @Override
        public String toString() {
            return "Hmac[keyId=" + keyId + "]";
        }
    }

    static String requireKeyId(@Nullable String keyId, String property) {
        if (keyId == null || keyId.isBlank()) {
            throw new IllegalStateException(PREFIX + property + " is required");
        }
        if (!KEY_ID.matcher(keyId).matches()) {
            throw new IllegalStateException(PREFIX + property + " must match " + KEY_ID.pattern());
        }
        return keyId;
    }

    /**
     * @param exactLength the required length, or 0 for "at least {@code minLength}"
     */
    static byte[] decodeKey(
            @Nullable String base64, String property, int minLength, int exactLength) {
        if (base64 == null || base64.isBlank()) {
            throw new IllegalStateException(PREFIX + property + " is required");
        }
        String rule =
                exactLength > 0
                        ? " must be " + exactLength + " bytes, base64-encoded"
                        : " must be at least " + minLength + " bytes, base64-encoded";
        byte[] key;
        try {
            key = Base64.getDecoder().decode(base64.strip());
        } catch (IllegalArgumentException e) {
            // Not chained: the decoder's message can quote the offending character.
            throw new IllegalStateException(PREFIX + property + rule);
        }
        if (exactLength > 0 ? key.length != exactLength : key.length < minLength) {
            throw new IllegalStateException(PREFIX + property + rule);
        }
        return key;
    }
}
