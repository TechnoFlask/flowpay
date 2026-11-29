package io.github.technoflask.flowpay.reporting.flow.api;

import static io.github.technoflask.flowpay.reporting.shared.ConsumedFormats.AMOUNT;
import static io.github.technoflask.flowpay.reporting.shared.ConsumedFormats.CURRENCY;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * The part of wallet-service's {@code TransferCompleted} that a Transfer fact needs, and nothing
 * more (ADR-0014): the Transfer's id, both Customers' and Wallets' IDs, their Handles and the note
 * are ignored when deserializing, so they never reach the service past it. A local tolerant reader
 * of the producer's record in {@code libs/contracts} (ADR-0011); one that fails validation is a
 * poison event, sent to the DLT.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record TransferCompletedPayload(
        @NotNull @Pattern(regexp = AMOUNT) String amount,
        @NotNull @Pattern(regexp = CURRENCY) String currency)
        implements MovedMoney {

    /** The version of the event this reads. */
    static final int VERSION = 1;
}
