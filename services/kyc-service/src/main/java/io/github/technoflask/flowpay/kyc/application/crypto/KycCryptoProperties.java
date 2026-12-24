package io.github.technoflask.flowpay.kyc.application.crypto;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The two Tink keysets, as JSON. Two keysets, never one key for two purposes.
 *
 * <p>Binding only collects the strings. {@link EvidenceCipher#from} and {@link PanHmac#from} load
 * them when the beans are created, so a bad keyset fails startup with a message that names the
 * property and never shows its value. (A failed binding would print the value.)
 *
 * <p>Both are nullable: an unset property binds as null, and is reported when loading, not by the
 * binding. From the environment: {@code FLOWPAY_KYC_CRYPTO_EVIDENCE_KEYSET} and {@code
 * FLOWPAY_KYC_CRYPTO_PAN_KEYSET}.
 *
 * @param evidenceKeyset AES256_GCM, for the evidence. Rotate by adding a key and making it primary;
 *     keep the old one while rows use it.
 * @param panKeyset HMAC_SHA256_256BITTAG, for the PAN fingerprint
 */
@ConfigurationProperties("flowpay.kyc.crypto")
public record KycCryptoProperties(@Nullable String evidenceKeyset, @Nullable String panKeyset) {

    @Override
    public String toString() {
        return "KycCryptoProperties[evidenceKeyset="
                + mask(evidenceKeyset)
                + ", panKeyset="
                + mask(panKeyset)
                + "]";
    }

    private static String mask(@Nullable String keyset) {
        return keyset == null ? "null" : "***";
    }
}
