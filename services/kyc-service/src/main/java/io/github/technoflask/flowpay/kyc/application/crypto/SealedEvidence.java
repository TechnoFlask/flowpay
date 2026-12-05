package io.github.technoflask.flowpay.kyc.application.crypto;

import java.util.Arrays;
import java.util.Objects;

/**
 * Encrypted identity details, as stored in {@code kyc_evidence}.
 *
 * @param ciphertext {@code evidence_ciphertext}: Tink's AEAD output (key-id prefix, nonce,
 *     ciphertext, tag); Tink reads the key from it
 * @param keyId {@code evidence_key_id}: the Tink key it was sealed with, for people reading the row
 */
public record SealedEvidence(byte[] ciphertext, String keyId) {

    public SealedEvidence {
        ciphertext = ciphertext.clone();
        Objects.requireNonNull(keyId, "keyId");
    }

    @Override
    public byte[] ciphertext() {
        return ciphertext.clone();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof SealedEvidence that
                && Arrays.equals(ciphertext, that.ciphertext)
                && keyId.equals(that.keyId);
    }

    @Override
    public int hashCode() {
        return 31 * Arrays.hashCode(ciphertext) + keyId.hashCode();
    }

    @Override
    public String toString() {
        return "SealedEvidence[keyId=" + keyId + ", " + ciphertext.length + " bytes]";
    }
}
