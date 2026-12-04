package io.github.technoflask.flowpay.notification.inbox.api;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/**
 * The part of kyc-service's {@code KycRejected} that Notification reads. A local tolerant reader of
 * the producer's record in {@code libs/contracts} (ADR-0011); one that fails validation is a poison
 * event, sent to the DLT.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record KycRejectedPayload(@NotNull UUID customerId) {

    /** The version of the event this reads. */
    static final int VERSION = 1;
}
