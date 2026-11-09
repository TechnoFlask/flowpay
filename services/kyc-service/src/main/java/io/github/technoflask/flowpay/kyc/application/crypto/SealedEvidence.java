package io.github.technoflask.flowpay.kyc.application.crypto;

import java.util.Arrays;
import java.util.Objects;

/**
 * Encrypted identity details, as stored in {@code kyc_evidence}.
 *
 * @param ciphertext {@code evidence_ciphertext}: 12-byte nonce, then the AES-GCM ciphertext and its
 *     16-byte tag
 * @param keyId {@code evidence_key_id}: the key it was sealed with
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
