package io.github.technoflask.flowpay.kyc.application.crypto;

import com.google.crypto.tink.Aead;
import io.github.technoflask.flowpay.kyc.application.domain.DateOfBirth;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.LegalName;
import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.json.JsonMapper;

/**
 * Seals identity details with Tink's {@link Aead} (an AES256_GCM keyset) over the JSON {@code {pan,
 * legalName, dateOfBirth}}, and opens them again. Tink draws the nonce, lays out the bytes and
 * picks the key to open with from the ciphertext's key-id prefix, so a keyset with an older key
 * still opens what that key sealed.
 *
 * <p>The application id is the associated data, so evidence moved to another application's row
 * fails to open.
 *
 * <p>Opened evidence goes back through the value objects' constructors, which re-check every rule.
 * The age rules are not re-checked: they hold at submission only.
 */
public final class EvidenceCipher {

    // The evidence format is stored for years, so it must not follow the app's JSON settings.
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Aead aead;
    private final String primaryKeyId;

    private EvidenceCipher(Keysets.Loaded<Aead> keyset) {
        this.aead = keyset.primitive();
        this.primaryKeyId = keyset.primaryKeyId();
    }

    /**
     * @param keyset {@code flowpay.kyc.crypto.evidence-keyset}
     * @throws IllegalStateException naming the property, if the keyset is missing or invalid
     */
    public static EvidenceCipher from(@Nullable String keyset) {
        return new EvidenceCipher(Keysets.load(keyset, "evidence-keyset", Aead.class));
    }

    public SealedEvidence seal(UUID applicationId, IdentityDetails details) {
        byte[] plaintext =
                JSON.writeValueAsBytes(
                        new Evidence(
                                details.pan().value(),
                                details.legalName().value(),
                                details.dateOfBirth().value().toString()));
        try {
            return new SealedEvidence(
                    aead.encrypt(plaintext, associatedData(applicationId)), primaryKeyId);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Evidence could not be sealed", e);
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    /**
     * @throws EvidenceDecryptionException if no key in the keyset opens it for this application, or
     *     what it holds is not evidence
     */
    public IdentityDetails open(UUID applicationId, SealedEvidence sealed) {
        byte[] plaintext;
        try {
            plaintext = aead.decrypt(sealed.ciphertext(), associatedData(applicationId));
        } catch (GeneralSecurityException _) {
            // A missing key, a tampered or moved row: Tink doesn't say which, on purpose.
            throw new EvidenceDecryptionException(
                    applicationId, sealed.keyId(), "no key opens it for this application");
        }
        try {
            Evidence evidence = JSON.readValue(plaintext, Evidence.class);
            return new IdentityDetails(
                    LegalName.parse(evidence.legalName()),
                    new DateOfBirth(LocalDate.parse(evidence.dateOfBirth())),
                    Pan.parse(evidence.pan()));
        } catch (RuntimeException _) {
            // Not chained: JSON and date parse errors quote the input, which is the evidence.
            throw new EvidenceDecryptionException(applicationId, sealed.keyId(), "malformed");
        } finally {
            Arrays.fill(plaintext, (byte) 0);
        }
    }

    private static byte[] associatedData(UUID applicationId) {
        return ByteBuffer.allocate(16)
                .putLong(applicationId.getMostSignificantBits())
                .putLong(applicationId.getLeastSignificantBits())
                .array();
    }

    @Override
    public String toString() {
        return "EvidenceCipher[primaryKeyId=" + primaryKeyId + "]";
    }

    /** The stored JSON. The date is ISO {@code yyyy-MM-dd}. */
    private record Evidence(String pan, String legalName, String dateOfBirth) {}
}
