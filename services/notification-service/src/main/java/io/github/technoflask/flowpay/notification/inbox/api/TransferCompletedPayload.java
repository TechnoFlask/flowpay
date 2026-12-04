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
 * The part of wallet-service's {@code TransferCompleted} that Notification reads. A local tolerant
 * reader of the producer's record in {@code libs/contracts} (ADR-0011); one that fails validation
 * is a poison event, sent to the DLT.
 *
 * @param note the sender's own text, shown as it came: wallet-service bounds it, and a reader that
 *     refused a longer one would send a valid Transfer to the DLT
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record TransferCompletedPayload(
        @NotNull UUID senderCustomerId,
        @NotBlank @Size(max = HANDLE_MAX) String senderHandle,
        @NotNull UUID recipientCustomerId,
        @NotBlank @Size(max = HANDLE_MAX) String recipientHandle,
        @NotNull @Pattern(regexp = AMOUNT) String amount,
        @NotNull @Pattern(regexp = CURRENCY) String currency,
        @Nullable String note)
        implements CarriesAmount {

    /** The version of the event this reads. */
    static final int VERSION = 1;
}
