package io.github.technoflask.flowpay.kyc.application.crypto;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.technoflask.flowpay.kyc.application.domain.Pan;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class PanHmacTest {

    private static final Pan PAN = Pan.parse("ABCPE1234F");

    /**
     * Pins the algorithm against openssl: changing it would silently break uniqueness against
     * stored rows. Tink's output is 0x01, the key id (3041642773 = 0xb54bc915), then HMAC-SHA256
     * with the keyset's raw key (the last 32 bytes of its {@code HmacKey}):
     *
     * <pre>
     * printf 'ABCPE1234F' | openssl dgst -sha256 -mac HMAC \
     *     -macopt hexkey:3557d92eaf749c153555631a84158f4aecf66530a7ee2717df4dc54db81ee08e
     * </pre>
     */
    @Test
    void isTinksPrefixThenHmacSha256OverTheNormalisedPan() {
        PanHmac hmac = PanHmac.from(TestKeys.CONFIGURED_PAN_KEYSET);

        PanHmac.Digest digest = hmac.digest(Pan.parse("  abcpe1234f "));

        assertThat(HexFormat.of().formatHex(digest.value()))
                .isEqualTo(
                        "01b54bc915"
                                + "b1839175a10223c28a290bea2600046f4708b5e1420c1ef696d82f6213d7f483");
        assertThat(digest.keyId()).isEqualTo("3041642773");
    }

    @Test
    void samePanGivesTheSameDigest() {
        PanHmac hmac = PanHmac.from(TestKeys.panKeyset());

        assertThat(hmac.digest(PAN)).isEqualTo(hmac.digest(Pan.parse("abcpe1234f")));
    }

    @Test
    void differentPansGiveDifferentDigests() {
        PanHmac hmac = PanHmac.from(TestKeys.panKeyset());

        assertThat(hmac.digest(PAN)).isNotEqualTo(hmac.digest(Pan.parse("ABCPE1234G")));
    }

    /** With the key id in the prefix, another key's digest never matches. */
    @Test
    void differentKeysGiveDifferentDigests() {
        assertThat(PanHmac.from(TestKeys.panKeyset()).digest(PAN).value())
                .isNotEqualTo(PanHmac.from(TestKeys.panKeyset()).digest(PAN).value());
    }

    @Test
    void digestIsDefensivelyCopied() {
        PanHmac.Digest digest = PanHmac.from(TestKeys.panKeyset()).digest(PAN);
        byte[] original = digest.value();

        digest.value()[0] ^= 1;
        byte[] input = digest.value();
        PanHmac.Digest copy = new PanHmac.Digest(input, digest.keyId());
        input[1] ^= 1;

        assertThat(digest.value()).isEqualTo(original);
        assertThat(copy).isEqualTo(digest).hasSameHashCodeAs(digest);
    }

    @Test
    void toStringShowsTheKeyIdOnly() {
        PanHmac hmac = PanHmac.from(TestKeys.panKeyset());
        PanHmac.Digest digest = hmac.digest(PAN);

        assertThat(digest.toString())
                .isEqualTo("Digest[keyId=" + digest.keyId() + "]")
                .doesNotContain(HexFormat.of().formatHex(digest.value()));
        assertThat(hmac.toString()).isEqualTo("PanHmac[primaryKeyId=" + digest.keyId() + "]");
    }
}
