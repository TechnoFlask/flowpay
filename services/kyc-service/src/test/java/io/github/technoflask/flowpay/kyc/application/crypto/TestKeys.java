package io.github.technoflask.flowpay.kyc.application.crypto;

import com.google.crypto.tink.InsecureSecretKeyAccess;
import com.google.crypto.tink.KeysetHandle;
import com.google.crypto.tink.Parameters;
import com.google.crypto.tink.RegistryConfiguration;
import com.google.crypto.tink.TinkJsonProtoKeysetFormat;
import com.google.crypto.tink.aead.AeadConfig;
import com.google.crypto.tink.aead.PredefinedAeadParameters;
import com.google.crypto.tink.mac.MacConfig;
import com.google.crypto.tink.mac.PredefinedMacParameters;
import java.security.GeneralSecurityException;

/** Fresh Tink keysets, as JSON the way they arrive from configuration. */
final class TestKeys {

    /** src/test/resources/config/application.yml's: the fixed vectors in the tests use them. */
    static final String CONFIGURED_EVIDENCE_KEYSET =
            "{\"primaryKeyId\":3544557580,\"key\":[{\"keyData\":{\"typeUrl\":"
                    + "\"type.googleapis.com/google.crypto.tink.AesGcmKey\",\"value\":"
                    + "\"GiCcTbXej/Nc4+CP6QQmHVkkuKYXRWOm1mlw2kp9kQQL4w==\",\"keyMaterialType\":"
                    + "\"SYMMETRIC\"},\"status\":\"ENABLED\",\"keyId\":3544557580,"
                    + "\"outputPrefixType\":\"TINK\"}]}";

    static final String CONFIGURED_PAN_KEYSET =
            "{\"primaryKeyId\":3041642773,\"key\":[{\"keyData\":{\"typeUrl\":"
                    + "\"type.googleapis.com/google.crypto.tink.HmacKey\",\"value\":"
                    + "\"EgQIAxAgGiA1V9kur3ScFTVVYxqEFY9K7PZlMKfuJxffTcVNuB7gjg==\","
                    + "\"keyMaterialType\":\"SYMMETRIC\"},\"status\":\"ENABLED\",\"keyId\":3041642773,"
                    + "\"outputPrefixType\":\"TINK\"}]}";

    static {
        try {
            AeadConfig.register();
            MacConfig.register();
        } catch (GeneralSecurityException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    static String evidenceKeyset() {
        return json(generate(PredefinedAeadParameters.AES256_GCM));
    }

    static String panKeyset() {
        return json(generate(PredefinedMacParameters.HMAC_SHA256_256BITTAG));
    }

    /** The keyset with a new AES256_GCM key added as primary; the old keys stay. */
    static String rotated(String evidenceKeyset) {
        try {
            KeysetHandle old =
                    TinkJsonProtoKeysetFormat.parseKeyset(
                            evidenceKeyset,
                            RegistryConfiguration.get(),
                            InsecureSecretKeyAccess.get());
            return json(
                    KeysetHandle.newBuilder(old)
                            .addEntry(
                                    KeysetHandle.generateEntryFromParameters(
                                                    PredefinedAeadParameters.AES256_GCM)
                                            .withRandomId()
                                            .makePrimary())
                            .build());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static KeysetHandle generate(Parameters parameters) {
        try {
            return KeysetHandle.generateNew(parameters, RegistryConfiguration.get());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String json(KeysetHandle keyset) {
        try {
            return TinkJsonProtoKeysetFormat.serializeKeyset(
                    keyset, RegistryConfiguration.get(), InsecureSecretKeyAccess.get());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private TestKeys() {}
}
