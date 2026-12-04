package io.github.technoflask.flowpay.notification.inbox.api;

import static io.github.technoflask.flowpay.notification.inbox.api.ConsumedFormats.AMOUNT;
import static io.github.technoflask.flowpay.notification.inbox.api.ConsumedFormats.CURRENCY;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

/**
 * The part of wallet-service's {@code FundingCompleted} that Notification reads. A local tolerant
 * reader of the producer's record in {@code libs/contracts} (ADR-0011); one that fails validation
 * is a poison event, sent to the DLT.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record FundingCompletedPayload(
        @NotNull UUID customerId,
        @NotNull @Pattern(regexp = AMOUNT) String amount,
        @NotNull @Pattern(regexp = CURRENCY) String currency)
        implements CarriesAmount {

    /** The version of the event this reads. */
    static final int VERSION = 1;
}
