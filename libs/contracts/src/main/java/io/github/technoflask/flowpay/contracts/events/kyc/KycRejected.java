package io.github.technoflask.flowpay.contracts.events.kyc;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Payload of {@code flowpay.kyc.KycRejected} v1, on topic {@code flowpay.kyc.application}, keyed by
 * the KYC application id (also {@code ce_subject}). notification-service tells the Customer.
 *
 * <p>No Rejection Reason (decided in #10): other services read this topic, {@code DUPLICATE_PAN}
 * must never leave kyc-service, and {@code GET /v1/kyc/applications/current} already shows the
 * Customer what they may see.
 *
 * @param rejectedAt when the Identity Registry answered
 */
public record KycRejected(UUID customerId, Instant rejectedAt) {

    public static final String TYPE = "flowpay.kyc.KycRejected";

    /** The topic it is published on; a consumer's listener names it from here. */
    public static final String TOPIC = "flowpay.kyc.application";

    public static final int VERSION = 1;

    public KycRejected {
        Objects.requireNonNull(customerId, "customerId");
        Objects.requireNonNull(rejectedAt, "rejectedAt");
    }
}
