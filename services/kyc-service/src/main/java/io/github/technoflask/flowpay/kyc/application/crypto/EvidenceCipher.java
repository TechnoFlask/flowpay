package io.github.technoflask.flowpay.kyc.application.crypto;

import io.github.technoflask.flowpay.kyc.application.domain.DateOfBirth;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.LegalName;
import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

/**
 * Seals identity details as AES-256-GCM over the JSON {@code {pan, legalName, dateOfBirth}}, and
 * opens them again.
 *
 * <p>Each seal draws a fresh random 12-byte nonce. The application id is the additional
 * authenticated data, so evidence moved to another application's row fails to open.
 *
 * <p>Opened evidence goes back through the value objects' constructors, which re-check every rule.
 * The age rules are not re-checked: they hold at submission only.
 */
public final class EvidenceCipher {

    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int KEY_BYTES = 32;
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    // The evidence format is stored for years, so it must not follow the app's JSON settings.
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final String activeKeyId;
    private final Map<String, SecretKey> keys;
    private final SecureRandom random = new SecureRandom();

    private EvidenceCipher(String activeKeyId, Map<String, SecretKey> keys) {
        this.activeKeyId = activeKeyId;
        this.keys = Map.copyOf(keys);
    }

    /**
     * @throws IllegalStateException naming the property that is missing or invalid
     */
    public static EvidenceCipher from(KycCryptoProperties.@Nullable Encryption properties) {
        KycCryptoProperties.Encryption encryption =
                properties == null
                        ? new KycCryptoProperties.Encryption(null, Map.of())
                        : properties;
        String activeKeyId =
                KycCryptoProperties.requireKeyId(
                        encryption.activeKeyId(), "encryption.active-key-id");
        if (!encryption.keys().containsKey(activeKeyId)) {
            throw new IllegalStateException(
                    KycCryptoProperties.PREFIX + "encryption.keys." + activeKeyId + " is required");
        }
        Map<String, SecretKey> keys = new TreeMap<>();
        new TreeMap<>(encryption.keys())
                .forEach(
                        (id, base64) -> {
                            String property = "encryption.keys." + id;
                            KycCryptoProperties.requireKeyId(id, property);
                            byte[] key =
                                    KycCryptoProperties.decodeKey(
                                            base64, property, KEY_BYTES, KEY_BYTES);
                            keys.put(id, new SecretKeySpec(key, "AES"));
                        });
        return new EvidenceCipher(activeKeyId, keys);
    }

    public SealedEvidence seal(UUID applicationId, IdentityDetails details) {
        byte[] plaintext =
                JSON.writeValueAsBytes(
                        new Evidence(
                                details.pan().value(),
                                details.legalName().value(),
                                details.dateOfBirth().value().toString()));
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(
                    Cipher.ENCRYPT_MODE,
                    keys.get(activeKeyId),
                    new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad(applicationId));
            byte[] out = new byte[NONCE_BYTES + cipher.getOutputSize(plaintext.length)];
            System.arraycopy(nonce, 0, out, 0, NONCE_BYTES);
            cipher.doFinal(plaintext, 0, plaintext.length, out, NONCE_BYTES);
            return new SealedEvidence(out, activeKeyId);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(TRANSFORMATION + " failed to seal", e);
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    /**
     * @throws EvidenceDecryptionException if the evidence cannot be opened with the stored key id
     *     for this application
     */
    public IdentityDetails open(UUID applicationId, SealedEvidence sealed) {
        SecretKey key = keys.get(sealed.keyId());
        if (key == null) {
            throw new EvidenceDecryptionException(applicationId, sealed.keyId(), "unknown key id");
        }
        byte[] stored = sealed.ciphertext();
        if (stored.length < NONCE_BYTES + TAG_BITS / 8) {
            throw new EvidenceDecryptionException(applicationId, sealed.keyId(), "too short");
        }
        byte[] plaintext;
        try {
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(
                    Cipher.DECRYPT_MODE,
                    key,
                    new GCMParameterSpec(TAG_BITS, stored, 0, NONCE_BYTES));
            cipher.updateAAD(aad(applicationId));
            plaintext = cipher.doFinal(stored, NONCE_BYTES, stored.length - NONCE_BYTES);
        } catch (AEADBadTagException e) {
            throw new EvidenceDecryptionException(
                    applicationId, sealed.keyId(), "authentication failed");
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(TRANSFORMATION + " failed to open", e);
        }
        try {
            Evidence evidence = JSON.readValue(plaintext, Evidence.class);
            return new IdentityDetails(
                    LegalName.parse(evidence.legalName()),
                    new DateOfBirth(LocalDate.parse(evidence.dateOfBirth())),
                    Pan.parse(evidence.pan()));
        } catch (RuntimeException e) {
            // Not chained: JSON and date parse errors quote the input, which is the evidence.
            throw new EvidenceDecryptionException(applicationId, sealed.keyId(), "malformed");
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    private static byte[] aad(UUID applicationId) {
        return ByteBuffer.allocate(16)
                .putLong(applicationId.getMostSignificantBits())
                .putLong(applicationId.getLeastSignificantBits())
                .array();
    }

    @Override
    public String toString() {
        return "EvidenceCipher[activeKeyId=" + activeKeyId + ", keyIds=" + keys.keySet() + "]";
    }

    /** The stored JSON. The date is ISO {@code yyyy-MM-dd}. */
    private record Evidence(String pan, String legalName, String dateOfBirth) {}
}
