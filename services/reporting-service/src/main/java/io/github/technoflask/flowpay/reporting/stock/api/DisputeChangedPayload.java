package io.github.technoflask.flowpay.reporting.stock.api;

import static io.github.technoflask.flowpay.reporting.shared.ConsumedFormats.AMOUNT;
import static io.github.technoflask.flowpay.reporting.shared.ConsumedFormats.CURRENCY;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * payment-service's {@code DisputeOpened}, {@code DisputeWon} and {@code DisputeLost} share this
 * payload; the event's type says which status it reports. All of it is read: the dispute's opaque
 * id and the disputed amount name no person (ADR-0014). A local tolerant reader of the producer's
 * records in {@code libs/contracts} (ADR-0011); one that fails validation is a poison event, sent
 * to the DLT.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record DisputeChangedPayload(
        @NotBlank @Size(max = 255) String disputeId,
        @NotNull @Pattern(regexp = AMOUNT) String amount,
        @NotNull @Pattern(regexp = CURRENCY) String currency) {

    /** The version of the events this reads. */
    static final int VERSION = 1;
}
