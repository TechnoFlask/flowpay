package io.github.technoflask.flowpay.kyc.application.crypto;

import com.google.crypto.tink.Mac;
import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A keyed fingerprint of a PAN, so the database can tell whether a PAN is already Verified ({@code
 * uq_kyc_application_verified_pan}) without storing it. Tink's {@link Mac} over an
 * HMAC_SHA256_256BITTAG keyset.
 *
 * <p>It covers the normalised PAN alone: with the name or date of birth mixed in, the same PAN
 * under another name would get another value and slip past the uniqueness check. It is keyed
 * because there are only about 10^11 PANs, so a plain hash could be reversed by trying them all.
 *
 * <p>The digest starts with Tink's 5-byte key-id prefix, so a digest made with another key never
 * equals this one. Changing the primary key means recomputing every stored digest.
 */
public final class PanHmac {

    private final Mac mac;
    private final String primaryKeyId;

    private PanHmac(Keysets.Loaded<Mac> keyset) {
        this.mac = keyset.primitive();
        this.primaryKeyId = keyset.primaryKeyId();
    }

    /**
     * @param keyset {@code flowpay.kyc.crypto.pan-keyset}
     * @throws IllegalStateException naming the property, if the keyset is missing or invalid
     */
    public static PanHmac from(@Nullable String keyset) {
        return new PanHmac(Keysets.load(keyset, "pan-keyset", Mac.class));
    }

    public Digest digest(Pan pan) {
        try {
            return new Digest(
                    mac.computeMac(pan.value().getBytes(StandardCharsets.US_ASCII)), primaryKeyId);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("The PAN fingerprint could not be computed", e);
        }
    }

    @Override
    public String toString() {
        return "PanHmac[primaryKeyId=" + primaryKeyId + "]";
    }

    /**
     * @param value stored as {@code pan_hmac}: Tink's key-id prefix, then the 32-byte tag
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
