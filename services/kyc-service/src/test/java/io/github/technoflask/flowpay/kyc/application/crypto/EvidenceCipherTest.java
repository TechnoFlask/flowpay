package io.github.technoflask.flowpay.kyc.application.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.technoflask.flowpay.kyc.application.domain.DateOfBirth;
import io.github.technoflask.flowpay.kyc.application.domain.IdentityDetails;
import io.github.technoflask.flowpay.kyc.application.domain.LegalName;
import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Tink's Aead itself is Tink's to test; these check how kyc uses it. */
class EvidenceCipherTest {

    private static final IdentityDetails DETAILS =
            new IdentityDetails(
                    LegalName.parse("Ananya Verma"),
                    new DateOfBirth(LocalDate.of(1990, 4, 12)),
                    Pan.parse("ABCPE1234F"));
    private static final UUID APPLICATION = UUID.randomUUID();

    /** Tink's prefix: a version byte and the 4-byte key id. Then GCM's 12-byte nonce. */
    private static final int PREFIX = 5;

    private static final int NONCE = 12;
    private static final int TAG = 16;

    private final String keyset = TestKeys.evidenceKeyset();
    private final EvidenceCipher cipher = EvidenceCipher.from(keyset);

    @Test
    void roundTrips() {
        SealedEvidence sealed = cipher.seal(APPLICATION, DETAILS);

        assertThat(sealed.keyId()).matches("[0-9]+");
        assertThat(cipher.open(APPLICATION, sealed)).isEqualTo(DETAILS);
    }

    /**
     * Sealed once with the test keyset (Tink 1.24): evidence is kept for years, so a Tink upgrade
     * or a change here must still open it.
     */
    @Test
    void opensEvidenceSealedEarlier() {
        SealedEvidence sealed =
                new SealedEvidence(
                        Base64.getDecoder()
                                .decode(
                                        "AdNFqAy1puHFQWavB4Qu4N3jtap1PBE15VPiusIPWRhUp5uOjJ6EQ7nK"
                                                + "GAlvOE1BlMjGbD1TuuB8zBfk7RRIbrBtvdcfxnXHBRiSsL01"
                                                + "ASGEZMvbgqzQatfEPLDYEdvc2umXyPGJv/klJAc="),
                        "3544557580");

        assertThat(
                        EvidenceCipher.from(TestKeys.CONFIGURED_EVIDENCE_KEYSET)
                                .open(
                                        UUID.fromString("0192f1a0-0000-7000-8000-000000000001"),
                                        sealed))
                .isEqualTo(DETAILS);
    }

    @Test
    void roundTripsANonLatinName() {
        IdentityDetails details =
                new IdentityDetails(
                        LegalName.parse("अनन्या वर्मा"), DETAILS.dateOfBirth(), DETAILS.pan());

        assertThat(cipher.open(APPLICATION, cipher.seal(APPLICATION, details))).isEqualTo(details);
    }

    @Test
    void isTinksPrefixThenNonceCiphertextAndTag() {
        byte[] ciphertext = cipher.seal(APPLICATION, DETAILS).ciphertext();
        String json =
                "{\"pan\":\"ABCPE1234F\",\"legalName\":\"Ananya Verma\","
                        + "\"dateOfBirth\":\"1990-04-12\"}";

        assertThat(ciphertext)
                .hasSize(PREFIX + NONCE + json.getBytes(StandardCharsets.UTF_8).length + TAG);
    }

    @Test
    void usesAFreshNonceEachTime() {
        byte[] first = cipher.seal(APPLICATION, DETAILS).ciphertext();
        byte[] second = cipher.seal(APPLICATION, DETAILS).ciphertext();

        assertThat(Arrays.copyOfRange(first, PREFIX, PREFIX + NONCE))
                .isNotEqualTo(Arrays.copyOfRange(second, PREFIX, PREFIX + NONCE));
        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void ciphertextDoesNotContainThePlaintext() {
        String ciphertext =
                new String(
                        cipher.seal(APPLICATION, DETAILS).ciphertext(),
                        StandardCharsets.ISO_8859_1);

        assertThat(ciphertext).doesNotContain("ABCPE1234F", "Ananya", "1990");
    }

    @Test
    void cannotBeOpenedForAnotherApplication() {
        SealedEvidence sealed = cipher.seal(APPLICATION, DETAILS);

        assertThatThrownBy(() -> cipher.open(UUID.randomUUID(), sealed))
                .isInstanceOf(EvidenceDecryptionException.class);
    }

    @Test
    void rejectsATamperedCiphertext() {
        SealedEvidence sealed = cipher.seal(APPLICATION, DETAILS);

        for (int i : new int[] {0, 1, PREFIX, PREFIX + NONCE, sealed.ciphertext().length - 1}) {
            byte[] tampered = sealed.ciphertext();
            tampered[i] ^= 1;

            assertThatThrownBy(
                            () ->
                                    cipher.open(
                                            APPLICATION,
                                            new SealedEvidence(tampered, sealed.keyId())))
                    .as("byte %d flipped", i)
                    .isInstanceOf(EvidenceDecryptionException.class);
        }
    }

    @Test
    void rejectsATruncatedCiphertext() {
        SealedEvidence sealed = cipher.seal(APPLICATION, DETAILS);
        int length = sealed.ciphertext().length;

        for (int cut :
                new int[] {
                    0, PREFIX - 1, PREFIX + NONCE - 1, PREFIX + NONCE + TAG - 1, length - 1
                }) {
            byte[] truncated = Arrays.copyOf(sealed.ciphertext(), cut);

            assertThatThrownBy(
                            () ->
                                    cipher.open(
                                            APPLICATION,
                                            new SealedEvidence(truncated, sealed.keyId())))
                    .as("length %d", cut)
                    .isInstanceOf(EvidenceDecryptionException.class);
        }
    }

    @Test
    void rejectsEvidenceSealedWithAKeyOutsideTheKeyset() {
        SealedEvidence sealed =
                EvidenceCipher.from(TestKeys.evidenceKeyset()).seal(APPLICATION, DETAILS);

        assertThatThrownBy(() -> cipher.open(APPLICATION, sealed))
                .isInstanceOf(EvidenceDecryptionException.class)
                .hasMessageContaining(sealed.keyId());
    }

    @Test
    void afterRotationSealsWithTheNewKeyAndStillOpensTheOld() {
        SealedEvidence old = cipher.seal(APPLICATION, DETAILS);
        EvidenceCipher rotated = EvidenceCipher.from(TestKeys.rotated(keyset));

        assertThat(rotated.seal(APPLICATION, DETAILS).keyId()).isNotEqualTo(old.keyId());
        assertThat(rotated.open(APPLICATION, old)).isEqualTo(DETAILS);
    }

    @Test
    void failuresDoNotRevealTheEvidence() {
        SealedEvidence sealed = cipher.seal(APPLICATION, DETAILS);

        assertThatThrownBy(() -> cipher.open(UUID.randomUUID(), sealed))
                .satisfies(
                        e -> {
                            for (Throwable t = e; t != null; t = t.getCause()) {
                                assertThat(String.valueOf(t.getMessage()))
                                        .doesNotContain("ABCPE1234F", "Ananya", "1990");
                            }
                        });
    }

    @Test
    void sealedEvidenceIsCopiedAndShowsTheKeyIdOnly() {
        SealedEvidence sealed = cipher.seal(APPLICATION, DETAILS);
        byte[] original = sealed.ciphertext();

        sealed.ciphertext()[0] ^= 1;

        assertThat(sealed.ciphertext()).isEqualTo(original);
        assertThat(new SealedEvidence(original, sealed.keyId()))
                .isEqualTo(sealed)
                .hasSameHashCodeAs(sealed);
        assertThat(sealed)
                .hasToString(
                        "SealedEvidence[keyId="
                                + sealed.keyId()
                                + ", "
                                + original.length
                                + " bytes]");
    }

    @Test
    void toStringsDoNotRevealKeys() {
        KycCryptoProperties properties = new KycCryptoProperties(keyset, TestKeys.panKeyset());

        assertThat(cipher.toString()).doesNotContain("value").startsWith("EvidenceCipher[");
        assertThat(properties.toString())
                .isEqualTo("KycCryptoProperties[evidenceKeyset=***, panKeyset=***]");
    }
}
