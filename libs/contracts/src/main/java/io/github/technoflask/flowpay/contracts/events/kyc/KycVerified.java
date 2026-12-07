package io.github.technoflask.flowpay.contracts.events.kyc;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Payload of {@code flowpay.kyc.KycVerified} v1, on topic {@code flowpay.kyc.application}, keyed by
 * the KYC application id (also {@code ce_subject}). wallet-service provisions the Wallet from it
 * (ADR-0003) and notification-service tells the Customer. No PII (decided in #10, replacing the
 * issue's displayName and phone).
 *
 * @param verifiedAt when the Identity Registry confirmed the application
 */
public record KycVerified(UUID customerId, Instant verifiedAt) {

    public static final String TYPE = "flowpay.kyc.KycVerified";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.kyc.application";

    public static final int VERSION = 1;

    public KycVerified {
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(verifiedAt, "verifiedAt");
    }
}
