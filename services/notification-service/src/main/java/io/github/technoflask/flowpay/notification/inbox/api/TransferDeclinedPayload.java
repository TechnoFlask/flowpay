package io.github.technoflask.flowpay.notification.inbox.api;

import static io.github.technoflask.flowpay.notification.inbox.api.ConsumedFormats.AMOUNT;
import static io.github.technoflask.flowpay.notification.inbox.api.ConsumedFormats.CURRENCY;
import static io.github.technoflask.flowpay.notification.inbox.api.ConsumedFormats.HANDLE_MAX;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The part of wallet-service's {@code TransferDeclined} that Notification reads. A local tolerant
 * reader of the producer's record in {@code libs/contracts} (ADR-0011); one that fails validation
 * is a poison event, sent to the DLT.
 *
 * @param reason free text here, already the one the sender may see: an unknown one, or none, gets
 *     the message without a reason
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record TransferDeclinedPayload(
        @NotNull UUID senderCustomerId,
        @NotBlank @Size(max = HANDLE_MAX) String recipientHandle,
        @NotNull @Pattern(regexp = AMOUNT) String amount,
        @NotNull @Pattern(regexp = CURRENCY) String currency,
        @Nullable String reason)
        implements CarriesAmount {

    /** The version of the event this reads. */
    static final int VERSION = 1;
}
