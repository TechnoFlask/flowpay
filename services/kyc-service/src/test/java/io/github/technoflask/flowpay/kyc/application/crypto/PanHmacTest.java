package io.github.technoflask.flowpay.kyc.application.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class PanHmacTest {

    private static final Pan PAN = Pan.parse("ABCPE1234F");

    @Test
    void isHmacSha256OverTheNormalisedPan() {
        // Key 0x00..0x1f. Expected value from:
        //   printf 'ABCPE1234F' | openssl dgst -sha256 -mac HMAC -macopt hexkey:0001...1f
        // Pins the algorithm: changing it would silently break uniqueness against stored rows.
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; i++) {
            key[i] = (byte) i;
        }
        PanHmac hmac =
                PanHmac.from(
                        new KycCryptoProperties.Hmac(
                                "k1", java.util.Base64.getEncoder().encodeToString(key)));

        PanHmac.Digest digest = hmac.digest(Pan.parse("  abcpe1234f "));

        assertThat(HexFormat.of().formatHex(digest.value()))
                .isEqualTo("333bec6096ed665269070f58e3852ef8cf148bb3b73b2293d3f9109d8f4c608b");
        assertThat(digest.keyId()).isEqualTo("k1");
    }

    @Test
    void samePanGivesTheSameDigest() {
        PanHmac hmac = PanHmac.from(TestKeys.hmac("k1"));

        assertThat(hmac.digest(PAN)).isEqualTo(hmac.digest(Pan.parse("abcpe1234f")));
    }

    @Test
    void differentPansGiveDifferentDigests() {
        PanHmac hmac = PanHmac.from(TestKeys.hmac("k1"));

        assertThat(hmac.digest(PAN)).isNotEqualTo(hmac.digest(Pan.parse("ABCPE1234G")));
    }

    @Test
    void differentKeysGiveDifferentDigests() {
        assertThat(PanHmac.from(TestKeys.hmac("k1")).digest(PAN))
                .isNotEqualTo(PanHmac.from(TestKeys.hmac("k1")).digest(PAN));
    }

    @Test
    void digestIsDefensivelyCopied() {
        PanHmac.Digest digest = PanHmac.from(TestKeys.hmac("k1")).digest(PAN);
        byte[] original = digest.value();

        digest.value()[0] ^= 1;
        byte[] input = digest.value();
        PanHmac.Digest copy = new PanHmac.Digest(input, "k1");
        input[1] ^= 1;

        assertThat(digest.value()).isEqualTo(original);
        assertThat(copy).isEqualTo(digest).hasSameHashCodeAs(digest);
    }

    @Test
    void toStringShowsTheKeyIdOnly() {
        KycCryptoProperties.Hmac properties = TestKeys.hmac("k1");
        PanHmac hmac = PanHmac.from(properties);
        PanHmac.Digest digest = hmac.digest(PAN);

        assertThat(digest.toString())
                .isEqualTo("Digest[keyId=k1]")
                .doesNotContain(HexFormat.of().formatHex(digest.value()));
        assertThat(hmac.toString()).doesNotContain(properties.key());
        assertThat(properties.toString()).doesNotContain(properties.key());
    }
}
