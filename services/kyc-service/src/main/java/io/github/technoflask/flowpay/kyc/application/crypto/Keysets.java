package io.github.technoflask.flowpay.kyc.application.crypto;

import com.google.crypto.tink.InsecureSecretKeyAccess;
import com.google.crypto.tink.KeysetHandle;
import com.google.crypto.tink.RegistryConfiguration;
import com.google.crypto.tink.TinkJsonProtoKeysetFormat;
import com.google.crypto.tink.aead.AeadConfig;
import com.google.crypto.tink.mac.MacConfig;
import java.security.GeneralSecurityException;
import org.jspecify.annotations.Nullable;

/**
 * Loads Tink keysets from configuration: JSON, as {@code tinkey create-keyset --out-format json}
 * writes them. One place, so both keysets fail startup the same way and neither reaches a message.
 */
final class Keysets {

    static final String PREFIX = "flowpay.kyc.crypto.";

    static {
        try {
            AeadConfig.register();
            MacConfig.register();
        } catch (GeneralSecurityException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private Keysets() {}

    /**
     * The keyset's primitive, such as {@code Aead} or {@code Mac}.
     *
     * @param property the property's name under {@link #PREFIX}, for the message
     * @throws IllegalStateException naming the property, if the keyset is missing, unreadable or of
     *     another kind
     */
    static <P> Loaded<P> load(@Nullable String json, String property, Class<P> primitive) {
        if (json == null || json.isBlank()) {
            throw new IllegalStateException(PREFIX + property + " is required");
        }
        KeysetHandle keyset;
        try {
            keyset =
                    TinkJsonProtoKeysetFormat.parseKeyset(
                            json, RegistryConfiguration.get(), InsecureSecretKeyAccess.get());
        } catch (GeneralSecurityException _) {
            // Not chained: a parser's message could quote the keyset.
            throw new IllegalStateException(PREFIX + property + " is not a Tink JSON keyset");
        }
        try {
            return new Loaded<>(
                    keyset.getPrimitive(RegistryConfiguration.get(), primitive),
                    Integer.toUnsignedString(keyset.getPrimary().getId()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(
                    PREFIX + property + " is not a " + primitive.getSimpleName() + " keyset", e);
        }
    }

    /**
     * @param primaryKeyId the primary key's id, unsigned decimal: stored beside what it produced
     */
    record Loaded<P>(P primitive, String primaryKeyId) {}
}
