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
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EvidenceCipherTest {

    private static final IdentityDetails DETAILS =
            new IdentityDetails(
                    LegalName.parse("Ananya Verma"),
                    new DateOfBirth(LocalDate.of(1990, 4, 12)),
                    Pan.parse("ABCPE1234F"));
    private static final UUID APPLICATION = UUID.randomUUID();

    private final EvidenceCipher cipher = EvidenceCipher.from(TestKeys.encryption("k1", "k1"));

    @Test
    void roundTrips() {
        SealedEvidence sealed = cipher.seal(APPLICATION, DETAILS);

        assertThat(sealed.keyId()).isEqualTo("k1");
        assertThat(cipher.open(APPLICATION, sealed)).isEqualTo(DETAILS);
    }

    @Test
    void roundTripsANonLatinName() {
        IdentityDetails details =
                new IdentityDetails(
                        LegalName.parse("अनन्या वर्मा"), DETAILS.dateOfBirth(), DETAILS.pan());

        assertThat(cipher.open(APPLICATION, cipher.seal(APPLICATION, details))).isEqualTo(details);
    }

    @Test
    void isNonceThenCiphertextThenTag() {
        byte[] ciphertext = cipher.seal(APPLICATION, DETAILS).ciphertext();
        String json =
                "{\"pan\":\"ABCPE1234F\",\"legalName\":\"Ananya Verma\","
                        + "\"dateOfBirth\":\"1990-04-12\"}";

        assertThat(ciphertext).hasSize(12 + json.getBytes(StandardCharsets.UTF_8).length + 16);
    }

    @Test
    void usesAFreshNonceEachTime() {
        byte[] first = cipher.seal(APPLICATION, DETAILS).ciphertext();
        byte[] second = cipher.seal(APPLICATION, DETAILS).ciphertext();

        assertThat(Arrays.copyOf(first, 12)).isNotEqualTo(Arrays.copyOf(second, 12));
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

        for (int i : new int[] {0, 12, sealed.ciphertext().length - 1}) {
            byte[] tampered = sealed.ciphertext();
            tampered[i] ^= 1;

            assertThatThrownBy(() -> cipher.open(APPLICATION, new SealedEvidence(tampered, "k1")))
                    .as("byte %d flipped", i)
                    .isInstanceOf(EvidenceDecryptionException.class);
        }
    }

    @Test
    void rejectsATruncatedCiphertext() {
        SealedEvidence sealed = cipher.seal(APPLICATION, DETAILS);

        for (int length : new int[] {0, 11, 27, sealed.ciphertext().length - 1}) {
            byte[] truncated = Arrays.copyOf(sealed.ciphertext(), length);

            assertThatThrownBy(() -> cipher.open(APPLICATION, new SealedEvidence(truncated, "k1")))
                    .as("length %d", length)
                    .isInstanceOf(EvidenceDecryptionException.class);
        }
    }

    @Test
    void rejectsAnUnknownKeyId() {
        SealedEvidence sealed = cipher.seal(APPLICATION, DETAILS);

        assertThatThrownBy(
                        () ->
                                cipher.open(
                                        APPLICATION, new SealedEvidence(sealed.ciphertext(), "k9")))
                .isInstanceOf(EvidenceDecryptionException.class)
                .hasMessageContaining("k9");
    }

    @Test
    void rejectsEvidenceSealedUnderTheSameIdButAnotherKey() {
        EvidenceCipher other = EvidenceCipher.from(TestKeys.encryption("k1", "k1"));
        SealedEvidence sealed = other.seal(APPLICATION, DETAILS);

        assertThatThrownBy(() -> cipher.open(APPLICATION, sealed))
                .isInstanceOf(EvidenceDecryptionException.class);
    }

    @Test
    void afterRotationSealsWithTheNewKeyAndStillOpensTheOld() {
        KycCryptoProperties.Encryption before = TestKeys.encryption("k1", "k1");
        SealedEvidence old = EvidenceCipher.from(before).seal(APPLICATION, DETAILS);
        EvidenceCipher rotated =
                EvidenceCipher.from(
                        new KycCryptoProperties.Encryption(
                                "k2",
                                Map.of("k1", before.keys().get("k1"), "k2", TestKeys.base64(32))));

        assertThat(rotated.seal(APPLICATION, DETAILS).keyId()).isEqualTo("k2");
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
        assertThat(new SealedEvidence(original, "k1")).isEqualTo(sealed).hasSameHashCodeAs(sealed);
        assertThat(sealed).hasToString("SealedEvidence[keyId=k1, " + original.length + " bytes]");
    }

    @Test
    void toStringsDoNotRevealKeys() {
        KycCryptoProperties.Encryption properties = TestKeys.encryption("k1", "k1");
        String key = properties.keys().get("k1");

        assertThat(EvidenceCipher.from(properties).toString()).doesNotContain(key);
        assertThat(properties.toString()).doesNotContain(key).contains("k1");
    }
}
