package io.github.technoflask.flowpay.kyc.application.crypto;

import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;

/**
 * A keyed fingerprint of a PAN, so the database can tell whether a PAN is already Verified ({@code
 * uq_kyc_application_verified_pan}) without storing it.
 *
 * <p>It covers the normalised PAN alone: with the name or date of birth mixed in, the same PAN
 * under another name would get another value and slip past the uniqueness check. It is keyed
 * because there are only about 10^11 PANs, so a plain hash could be reversed by trying them all.
 */
public final class PanHmac {

    private static final String ALGORITHM = "HmacSHA256";
    private static final int MIN_KEY_BYTES = 32;

    private final String keyId;
    private final SecretKey key;

    private PanHmac(String keyId, SecretKey key) {
        this.keyId = keyId;
        this.key = key;
    }

    /**
     * @throws IllegalStateException naming the property that is missing or invalid
     */
    public static PanHmac from(KycCryptoProperties.@Nullable Hmac properties) {
        KycCryptoProperties.Hmac hmac =
                properties == null ? new KycCryptoProperties.Hmac(null, null) : properties;
        String keyId = KycCryptoProperties.requireKeyId(hmac.keyId(), "hmac.key-id");
        byte[] key = KycCryptoProperties.decodeKey(hmac.key(), "hmac.key", MIN_KEY_BYTES, 0);
        return new PanHmac(keyId, new SecretKeySpec(key, ALGORITHM));
    }

    public Digest digest(Pan pan) {
        try {
            // Mac is not thread-safe; a new instance per call is cheap next to the request.
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return new Digest(mac.doFinal(pan.value().getBytes(StandardCharsets.US_ASCII)), keyId);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(ALGORITHM + " is unavailable", e);
        }
    }

    @Override
    public String toString() {
        return "PanHmac[keyId=" + keyId + "]";
    }

    /**
     * @param value stored as {@code pan_hmac}
     * @param keyId stored as {@code pan_hmac_key_id}
     */
    public record Digest(byte[] value, String keyId) {

        public Digest {
            value = value.clone();
            Objects.requireNonNull(keyId, "keyId");
        }

        @Override
        public byte[] value() {
            return value.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Digest that
                    && Arrays.equals(value, that.value)
                    && keyId.equals(that.keyId);
        }

        @Override
        public int hashCode() {
            return 31 * Arrays.hashCode(value) + keyId.hashCode();
        }

        @Override
        public String toString() {
            return "Digest[keyId=" + keyId + "]";
        }
    }
}
