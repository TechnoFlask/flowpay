package io.github.technoflask.flowpay.kyc.application.crypto;

import java.util.UUID;

/**
 * Stored evidence could not be opened: an unknown key id, a ciphertext that was altered or moved
 * from another application, or a wrong key. The message names the application and the key id, never
 * the evidence.
 */
public class EvidenceDecryptionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    EvidenceDecryptionException(UUID applicationId, String keyId, String reason) {
        super(
                "evidence of application "
                        + applicationId
                        + " (key id "
                        + keyId
                        + ") could not be opened: "
                        + reason);
    }
}
