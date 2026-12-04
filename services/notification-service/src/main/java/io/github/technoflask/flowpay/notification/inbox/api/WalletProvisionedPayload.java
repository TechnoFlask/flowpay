package io.github.technoflask.flowpay.notification.inbox.api;

import static io.github.technoflask.flowpay.notification.inbox.api.ConsumedFormats.HANDLE_MAX;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * The part of wallet-service's {@code WalletProvisioned} that Notification reads. A local tolerant
 * reader of the producer's record in {@code libs/contracts} (ADR-0011); one that fails validation
 * is a poison event, sent to the DLT.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record WalletProvisionedPayload(
        @NotNull UUID customerId, @NotBlank @Size(max = HANDLE_MAX) String handle) {

    /** The version of the event this reads. */
    static final int VERSION = 1;
}
